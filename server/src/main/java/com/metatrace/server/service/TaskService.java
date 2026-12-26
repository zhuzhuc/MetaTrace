package com.metatrace.server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.TaskDtos.*;
import com.metatrace.server.entity.*;
import com.metatrace.server.repository.AuditEventRepository;
import com.metatrace.server.repository.RuleVersionRepository;
import com.metatrace.server.repository.TaskRecordRepository;
import com.metatrace.server.repository.UserRepository;
import com.metatrace.server.security.AuthPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class TaskService {
    private static final ZoneId BJ_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM/dd");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(BJ_ZONE);

    private static final Set<String> VALID_FORMATS = Set.of("DOCX", "XLSX", "PPTX", "PDF", "JPEG", "PNG");
    private static final Set<String> VALID_DETECT = Set.of("SCANNED", "INCOMPLETE", "FAILED", "SKIPPED");
    private static final Set<String> VALID_OUTCOME = Set.of("CLEANED", "PARTIAL", "UNTOUCHED", "NO_HIT", "FAILED", "SKIPPED");
    private static final Set<String> VALID_RISK = Set.of("HIGH", "MEDIUM", "LOW", "NONE");

    private final TaskRecordRepository taskRepo;
    private final RuleVersionRepository ruleVersionRepo;
    private final AuditEventRepository auditRepo;
    private final UserRepository userRepo;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public TaskService(
        TaskRecordRepository taskRepo,
        RuleVersionRepository ruleVersionRepo,
        AuditEventRepository auditRepo,
        UserRepository userRepo,
        AuditService auditService,
        ObjectMapper objectMapper
    ) {
        this.taskRepo = taskRepo;
        this.ruleVersionRepo = ruleVersionRepo;
        this.auditRepo = auditRepo;
        this.userRepo = userRepo;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public SubmitResult submitTask(AuthPrincipal actor, TaskSubmitRequest req) {
        return submitTask(actor, req, "DESKTOP");
    }

    @Transactional
    public SubmitResult submitTask(AuthPrincipal actor, TaskSubmitRequest req, String clientType) {
        validateSubmitRequest(req);

        String payloadHash = computePayloadHash(req);
        Optional<TaskRecord> existingOpt = taskRepo.findByUserIdAndTaskUuid(actor.userId(), req.taskUuid().trim());
        if (existingOpt.isPresent()) {
            TaskRecord existing = existingOpt.get();
            if (existing.getPayloadHash().equals(payloadHash)) {
                return new SubmitResult(toDetail(existing), false);
            }
            throw new ApiException(HttpStatus.CONFLICT, "TASK_UUID_CONFLICT",
                "任务编号 " + req.taskUuid() + " 已存在且摘要内容不一致，禁止覆盖历史记录");
        }

        TaskRecord task = buildTaskEntity(actor, req, payloadHash, clientType);
        taskRepo.save(task);

        auditService.recordInTx(
            "OPERATION", actor, "TASK_SUBMITTED", "TASK", String.valueOf(task.getId()),
            "SUCCESS", "上报任务 " + formatDisplayId(task.getId()) + " (规则 v" + task.getRuleVersionNumber()
                + ", 扫描 " + task.getScannedFiles() + ", 命中 " + task.getHitFiles() + ", 清理 " + task.getCleanedFiles() + ")"
        );
        return new SubmitResult(toDetail(task), true);
    }

    // Match a contributing file group, not just the dominant status of a mixed task.
    public enum Metric { SCANNED, HIGH_BEFORE, HIGH_AFTER, HIT }

    public record SubmitResult(TaskDetailDto detail, boolean created) {}

    @Transactional(readOnly = true)
    public PageResponse<TaskListItemDto> listTasks(
        AuthPrincipal actor,
        String filterUsername,
        String q,
        String format,
        String metric,
        String risk,
        String status,
        Integer ruleVersion,
        Instant from,
        Instant to,
        int page,
        int size
    ) {
        Long scopedUserId = null;
        if (!actor.isGlobalScope()) {
            if (filterUsername != null && !filterUsername.isBlank()
                && !filterUsername.trim().equalsIgnoreCase(actor.username())) {
                auditService.recordDenied(actor, "AUTH_DENIED", "TASK", filterUsername, "普通用户尝试按其他账号筛选任务");
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "普通用户仅可查看本人任务，禁止查询其他账号");
            }
            scopedUserId = actor.userId();
            filterUsername = null;
        }

        Page<TaskRecord> p = taskRepo.search(
            scopedUserId,
            blankToNull(filterUsername),
            blankToNull(q),
            blankToNull(format),
            metric,
            blankToNull(risk),
            blankToNull(status),
            ruleVersion,
            from,
            to,
            PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)))
        );
        return new PageResponse<>(
            p.getContent().stream().map(this::toListItem).toList(),
            p.getTotalElements(),
            p.getNumber(),
            p.getSize(),
            p.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public TaskDetailDto getTask(AuthPrincipal actor, Long taskId) {
        TaskRecord task = taskRepo.findById(taskId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "任务不存在"));
        if (!actor.isGlobalScope() && !task.getUserId().equals(actor.userId())) {
            // Per spec 2.3 & P04: out-of-scope task returns 404 and logs audit event
            auditService.recordDenied(actor, "AUTH_DENIED", "TASK", String.valueOf(taskId), "尝试访问范围外任务详情");
            throw new ApiException(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "任务不存在");
        }
        return toDetail(task);
    }

    @Transactional(readOnly = true)
    public StatsResponse getStats(AuthPrincipal actor, Integer days, Instant from, Instant to) {
        Instant now = Instant.now();
        int rangeDays = days != null && days > 0 ? Math.min(days, 365) : 7;
        Instant effectiveTo = to != null ? to : now;
        Instant effectiveFrom = from != null ? from : effectiveTo.atZone(BJ_ZONE).toLocalDate().minusDays(rangeDays - 1L).atStartOfDay(BJ_ZONE).toInstant();

        LocalDate startDay = effectiveFrom.atZone(BJ_ZONE).toLocalDate();
        LocalDate endDay = effectiveTo.atZone(BJ_ZONE).toLocalDate();
        if (effectiveTo.isBefore(effectiveFrom) || endDay.isAfter(startDay.plusDays(364))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "统计区间需为 1 至 365 天");
        }
        Long scopedUserId = actor.isGlobalScope() ? null : actor.userId();
        List<TaskRecord> tasks = taskRepo.findForStats(scopedUserId, effectiveFrom, effectiveTo);

        int scanned = 0, hit = 0, cleaned = 0, partial = 0, untouched = 0, failed = 0, skipped = 0;
        int hBefore = 0, mBefore = 0, lBefore = 0, hAfter = 0, mAfter = 0, lAfter = 0;

        Map<LocalDate, int[]> daily = new LinkedHashMap<>();
        for (LocalDate d = startDay; !d.isAfter(endDay); d = d.plusDays(1)) {
            daily.put(d, new int[4]); // scanned, hit, cleaned, residualHigh
        }

        Map<String, int[]> fieldCounts = new LinkedHashMap<>();
        Map<String, String> fieldLabels = new HashMap<>();

        for (TaskRecord t : tasks) {
            scanned += t.getScannedFiles();
            hit += t.getHitFiles();
            cleaned += t.getCleanedFiles();
            partial += t.getPartialFiles();
            untouched += t.getUntouchedFiles();
            failed += t.getFailedFiles();
            skipped += t.getSkippedFiles();
            hBefore += t.getHighRiskBefore();
            mBefore += t.getMediumRiskBefore();
            lBefore += t.getLowRiskBefore();
            hAfter += t.getHighRiskAfter();
            mAfter += t.getMediumRiskAfter();
            lAfter += t.getLowRiskAfter();

            LocalDate day = t.getCompletedAt().atZone(BJ_ZONE).toLocalDate();
            int[] bucket = daily.computeIfAbsent(day, k -> new int[4]);
            bucket[0] += t.getScannedFiles();
            bucket[1] += t.getHitFiles();
            bucket[2] += t.getCleanedFiles();
            bucket[3] += t.getHighRiskAfter();

            for (TaskFieldStat fs : t.getFieldStats()) {
                int[] fc = fieldCounts.computeIfAbsent(fs.getFieldKey(), k -> new int[3]);
                fc[0] += fs.getHitCount();
                fc[1] += fs.getCleanedCount();
                fc[2] += fs.getResidualCount();
                fieldLabels.put(fs.getFieldKey(), fs.getFieldLabel());
            }
        }

        Double cleanRate = hit == 0 ? null : Math.round((cleaned * 1000.0) / hit) / 10.0;

        List<DailyTrendPoint> trend = daily.entrySet().stream()
            .map(e -> new DailyTrendPoint(DAY_FMT.format(e.getKey()), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3]))
            .toList();

        List<FieldDistItem> fieldDist = fieldCounts.entrySet().stream()
            .map(e -> new FieldDistItem(e.getKey(), fieldLabels.getOrDefault(e.getKey(), e.getKey()), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
            .sorted((a, b) -> Integer.compare(b.hitCount(), a.hitCount()))
            .toList();

        return new StatsResponse(
            tasks.size(), scanned, hit, cleaned, partial, untouched, failed, skipped,
            hBefore, mBefore, lBefore, hAfter, mAfter, lAfter,
            cleanRate, trend, fieldDist
        );
    }

    @Transactional(readOnly = true)
    public AuditOverviewDto getAuditOverview() {
        long lockedUsers = userRepo.findAll().stream().filter(User::isLockedNow).count();
        return new AuditOverviewDto(
            auditRepo.count(),
            auditRepo.countByAction("LOGIN_FAILED"),
            auditRepo.countByAction("TOKEN_REUSE_DETECTED"),
            auditRepo.countByAction("AUTH_DENIED"),
            auditRepo.countByActionIn(List.of("RULE_PUBLISHED", "RULE_ROLLED_BACK")),
            auditRepo.countByAction("AUDIT_EXPORTED"),
            lockedUsers
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEventDto> listAuditEvents(
        String category, String actor, String action, String outcome, Long taskId, Instant from, Instant to, int page, int size
    ) {
        Page<AuditEvent> p = auditRepo.search(
            blankToNull(category), blankToNull(actor), blankToNull(action), blankToNull(outcome),
            taskId == null ? null : taskId.toString(), from, to, PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)))
        );
        return new PageResponse<>(
            p.getContent().stream().map(this::toAuditDto).toList(),
            p.getTotalElements(),
            p.getNumber(),
            p.getSize(),
            p.getTotalPages()
        );
    }

    @Transactional
    public String exportAuditCsv(AuthPrincipal auditor, AuditExportRequest req) {
        List<AuditEvent> events = auditRepo.findForExport(
            blankToNull(req.category()), blankToNull(req.actor()),
            blankToNull(req.action()), blankToNull(req.outcome()),
            req.from(), req.to()
        );

        StringBuilder csv = new StringBuilder("\ufeff");
        csv.append("日志编号,时间(北京时间),分类,操作者,角色,动作,目标类型,目标编号,结果,说明,请求编号,来源IP\n");
        for (AuditEvent e : events) {
            csv.append(csvCell(String.valueOf(e.getId()))).append(',')
                .append(csvCell(TS_FMT.format(e.getCreatedAt()))).append(',')
                .append(csvCell(e.getEventCategory())).append(',')
                .append(csvCell(e.getActorUsername())).append(',')
                .append(csvCell(e.getActorRole())).append(',')
                .append(csvCell(e.getAction())).append(',')
                .append(csvCell(e.getTargetType())).append(',')
                .append(csvCell(e.getTargetId())).append(',')
                .append(csvCell(e.getOutcome())).append(',')
                .append(csvCell(e.getReason())).append(',')
                .append(csvCell(e.getRequestId())).append(',')
                .append(csvCell(e.getIpAddress())).append('\n');
        }

        String filterSummary = String.format(
            "导出审计日志 %d 条 (分类=%s, 操作者=%s, 动作=%s, 结果=%s, 开始=%s, 结束=%s)",
            events.size(),
            Objects.toString(req.category(), "全部"),
            Objects.toString(req.actor(), "全部"),
            Objects.toString(req.action(), "全部"),
            Objects.toString(req.outcome(), "全部"),
            Objects.toString(req.from(), "不限"), Objects.toString(req.to(), "不限")
        );
        auditService.recordInTx("OPERATION", auditor, "AUDIT_EXPORTED", "AUDIT", String.valueOf(events.size()), "SUCCESS", filterSummary);
        return csv.toString();
    }

    private void validateSubmitRequest(TaskSubmitRequest req) {
        if (req.taskUuid().trim().length() < 8 || req.taskUuid().trim().length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TASK_UUID", "任务 UUID 格式无效");
        }
        if (req.completedAt().isBefore(req.startedAt())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TIME_RANGE", "完成时间不能早于开始时间");
        }
        if (ruleVersionRepo.findByVersionNumber(req.ruleVersionNumber()).isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RULE_VERSION", "规则版本 v" + req.ruleVersionNumber() + " 不存在");
        }
        for (SummaryGroupInput g : req.summaryItems()) {
            if (!VALID_FORMATS.contains(g.fileFormat().toUpperCase())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FORMAT", "不支持的文件格式: " + g.fileFormat());
            }
            if (!VALID_DETECT.contains(g.detectStatus().toUpperCase())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DETECT_STATUS", "无效的检测状态: " + g.detectStatus());
            }
            if (!VALID_OUTCOME.contains(g.cleanOutcome().toUpperCase())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CLEAN_OUTCOME", "无效的清理结果: " + g.cleanOutcome());
            }
            if (!VALID_RISK.contains(g.riskBefore().toUpperCase()) || !VALID_RISK.contains(g.riskAfter().toUpperCase())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RISK", "无效的风险等级");
            }
            if (g.fileCount() <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COUNT", "文件数量必须大于 0");
            }
            // Conservative invariant: riskAfter cannot exceed riskBefore
            if (riskRank(g.riskAfter()) > riskRank(g.riskBefore())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INCONSISTENT_RISK", "清理后风险等级不能高于清理前");
            }
        }
        if (req.fieldStats() != null) {
            for (FieldStatInput f : req.fieldStats()) {
                if (f.hitCount() < 0 || f.cleanedCount() < 0 || f.residualCount() < 0) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "NEGATIVE_COUNT", "字段统计不允许负数");
                }
                if (f.cleanedCount() + f.residualCount() > f.hitCount()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INCONSISTENT_FIELD_STAT",
                        "字段 " + f.fieldKey() + " 的清理与残留计数之和超过命中数");
                }
            }
        }
    }

    private TaskRecord buildTaskEntity(AuthPrincipal actor, TaskSubmitRequest req, String payloadHash, String clientType) {
        TaskRecord task = new TaskRecord();
        task.setTaskUuid(req.taskUuid().trim());
        task.setUserId(actor.userId());
        task.setUsername(actor.username());
        task.setUserDisplayName(actor.displayName());
        task.setRuleVersionNumber(req.ruleVersionNumber());
        task.setClientType("WEB".equalsIgnoreCase(clientType) ? "WEB" : "DESKTOP");
        task.setStartedAt(req.startedAt());
        task.setCompletedAt(req.completedAt());
        task.setPayloadHash(payloadHash);

        int total = 0, scanned = 0, hit = 0, cleaned = 0, partial = 0, untouched = 0, noHit = 0, failed = 0, skipped = 0;
        int hb = 0, mb = 0, lb = 0, ha = 0, ma = 0, la = 0;
        Set<String> formatsSeen = new LinkedHashSet<>();
        int maxRiskBefore = 0;

        for (SummaryGroupInput g : req.summaryItems()) {
            String fmt = g.fileFormat().toUpperCase();
            String ds = g.detectStatus().toUpperCase();
            String co = g.cleanOutcome().toUpperCase();
            String rb = g.riskBefore().toUpperCase();
            String ra = ("UNTOUCHED".equals(co) || "FAILED".equals(co)) ? rb : g.riskAfter().toUpperCase();
            int c = g.fileCount();

            formatsSeen.add(fmt);
            total += c;

            if ("SCANNED".equals(ds)) {
                scanned += c;
                if (!"NONE".equals(rb)) {
                    hit += c;
                    maxRiskBefore = Math.max(maxRiskBefore, riskRank(rb));
                    switch (rb) {
                        case "HIGH" -> hb += c;
                        case "MEDIUM" -> mb += c;
                        case "LOW" -> lb += c;
                    }
                    switch (ra) {
                        case "HIGH" -> ha += c;
                        case "MEDIUM" -> ma += c;
                        case "LOW" -> la += c;
                    }
                    switch (co) {
                        case "CLEANED" -> { if ("NONE".equals(ra)) cleaned += c; else partial += c; }
                        case "PARTIAL" -> partial += c;
                        case "UNTOUCHED" -> untouched += c;
                        case "FAILED" -> failed += c;
                    }
                } else {
                    noHit += c;
                }
            } else if ("SKIPPED".equals(ds)) {
                skipped += c;
            } else {
                failed += c;
            }

            TaskSummaryItem item = new TaskSummaryItem();
            item.setTask(task);
            item.setFileFormat(fmt);
            item.setDetectStatus(ds);
            item.setCleanOutcome(co);
            item.setRiskBefore(rb);
            item.setRiskAfter(ra);
            item.setErrorCode(blankToNull(g.errorCode()));
            item.setFileCount(c);
            task.getSummaryItems().add(item);
        }

        if (req.fieldStats() != null) {
            for (FieldStatInput f : req.fieldStats()) {
                TaskFieldStat stat = new TaskFieldStat();
                stat.setTask(task);
                stat.setFieldKey(f.fieldKey().trim().toLowerCase());
                stat.setFieldLabel(f.fieldLabel().trim());
                stat.setHitCount(f.hitCount());
                stat.setCleanedCount(f.cleanedCount());
                stat.setResidualCount(f.residualCount());
                task.getFieldStats().add(stat);
            }
        }

        task.setTotalFiles(total);
        task.setScannedFiles(scanned);
        task.setHitFiles(hit);
        task.setCleanedFiles(cleaned);
        task.setPartialFiles(partial);
        task.setUntouchedFiles(untouched);
        task.setNoHitFiles(noHit);
        task.setFailedFiles(failed);
        task.setSkippedFiles(skipped);
        task.setHighRiskBefore(hb);
        task.setMediumRiskBefore(mb);
        task.setLowRiskBefore(lb);
        task.setHighRiskAfter(ha);
        task.setMediumRiskAfter(ma);
        task.setLowRiskAfter(la);

        task.setPrimaryFormat(formatsSeen.size() == 1 ? formatsSeen.iterator().next() : "MIXED");
        task.setPrimaryRiskBefore(rankToRisk(maxRiskBefore));

        if (hit == 0) {
            task.setPrimaryStatus(failed > 0 ? "FAILED" : "NO_HIT");
        } else if (cleaned == hit && failed == 0) {
            task.setPrimaryStatus("CLEANED");
        } else if (cleaned == 0 && partial == 0) {
            task.setPrimaryStatus(untouched > 0 ? "UNTOUCHED" : "FAILED");
        } else {
            task.setPrimaryStatus("PARTIAL");
        }

        return task;
    }

    private String computePayloadHash(TaskSubmitRequest req) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(req);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(json));
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "HASH_ERROR", "摘要校验计算失败");
        }
    }

    private int riskRank(String risk) {
        return switch (risk == null ? "NONE" : risk.toUpperCase()) {
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            case "LOW" -> 1;
            default -> 0;
        };
    }

    private String rankToRisk(int rank) {
        return switch (rank) {
            case 3 -> "HIGH";
            case 2 -> "MEDIUM";
            case 1 -> "LOW";
            default -> "NONE";
        };
    }

    private String formatDisplayId(Long id) {
        return "MT-" + (1000 + (id == null ? 0 : id));
    }

    private TaskListItemDto toListItem(TaskRecord t) {
        return new TaskListItemDto(
            t.getId(), t.getTaskUuid(), formatDisplayId(t.getId()),
            t.getUserId(), t.getUsername(), t.getUserDisplayName(),
            t.getRuleVersionNumber(), t.getPrimaryFormat(), t.getPrimaryRiskBefore(), t.getPrimaryStatus(),
            t.getTotalFiles(), t.getScannedFiles(), t.getHitFiles(), t.getCleanedFiles(),
            t.getPartialFiles(), t.getUntouchedFiles(), t.getNoHitFiles(), t.getFailedFiles(), t.getSkippedFiles(),
            t.getHighRiskBefore(), t.getHighRiskAfter(), t.getStartedAt(), t.getCompletedAt()
        );
    }

    private TaskDetailDto toDetail(TaskRecord t) {
        return new TaskDetailDto(
            toListItem(t),
            t.getMediumRiskBefore(), t.getLowRiskBefore(),
            t.getMediumRiskAfter(), t.getLowRiskAfter(),
            t.getSummaryItems().stream()
                .map(i -> new SummaryGroupDto(i.getFileFormat(), i.getDetectStatus(), i.getCleanOutcome(), i.getRiskBefore(), i.getRiskAfter(), i.getErrorCode(), i.getFileCount()))
                .toList(),
            t.getFieldStats().stream()
                .map(f -> new FieldStatDto(f.getFieldKey(), f.getFieldLabel(), f.getHitCount(), f.getCleanedCount(), f.getResidualCount()))
                .toList()
        );
    }

    private AuditEventDto toAuditDto(AuditEvent e) {
        return new AuditEventDto(
            e.getId(), e.getEventCategory(), e.getActorUserId(), e.getActorUsername(),
            e.getActorRole(), e.getAction(), e.getTargetType(), e.getTargetId(),
            e.getOutcome(), e.getReason(), e.getRequestId(), e.getIpAddress(), e.getCreatedAt()
        );
    }

    /**
     * Prevents CSV formula injection (Excel/Numbers/Calc) by prefixing cells starting with =, +, -, @, tab, CR with a single quote.
     */
    public static String csvCell(String raw) {
        if (raw == null) return "\"\"";
        String val = raw;
        if (!val.isEmpty()) {
            char first = val.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                val = "'" + val;
            }
        }
        return "\"" + val.replace("\"", "\"\"") + "\"";
    }

    private String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

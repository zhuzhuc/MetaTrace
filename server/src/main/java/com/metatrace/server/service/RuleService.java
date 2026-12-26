package com.metatrace.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.RuleDtos.*;
import com.metatrace.server.entity.RuleDraft;
import com.metatrace.server.entity.RuleItem;
import com.metatrace.server.entity.RuleVersion;
import com.metatrace.server.repository.RuleDraftRepository;
import com.metatrace.server.repository.RuleVersionRepository;
import com.metatrace.server.security.AuthPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class RuleService {
    private static final Set<String> VALID_RISKS = Set.of("HIGH", "MEDIUM", "LOW");
    private static final Map<String, Set<String>> ALLOWED_FIELD_FORMATS = Map.ofEntries(
        Map.entry("gps", Set.of("JPEG", "PNG")),
        Map.entry("machine_name", Set.of("DOCX", "XLSX", "PPTX")),
        Map.entry("author", Set.of("DOCX", "XLSX", "PPTX", "PDF", "JPEG", "PNG")),
        Map.entry("last_modified_by", Set.of("DOCX", "XLSX", "PPTX")),
        Map.entry("company", Set.of("DOCX", "XLSX", "PPTX")),
        Map.entry("device_model", Set.of("JPEG", "PNG")),
        Map.entry("camera_make", Set.of("JPEG", "PNG")),
        Map.entry("capture_time", Set.of("JPEG", "PNG")),
        Map.entry("software", Set.of("PDF", "DOCX", "XLSX", "PPTX", "PNG")),
        Map.entry("title", Set.of("PDF", "DOCX", "XLSX", "PPTX", "PNG")),
        Map.entry("subject", Set.of("PDF", "DOCX", "XLSX", "PPTX", "PNG")),
        Map.entry("keywords", Set.of("PDF", "DOCX", "XLSX", "PPTX", "PNG")),
        Map.entry("created_time", Set.of("DOCX", "XLSX", "PPTX", "PDF", "PNG"))
    );

    private final RuleVersionRepository versionRepo;
    private final RuleDraftRepository draftRepo;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public RuleService(
        RuleVersionRepository versionRepo,
        RuleDraftRepository draftRepo,
        AuditService auditService,
        ObjectMapper objectMapper
    ) {
        this.versionRepo = versionRepo;
        this.draftRepo = draftRepo;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public RuleVersionDto getActiveVersion() {
        RuleVersion active = versionRepo.findByActiveTrue()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ACTIVE_RULE", "尚无生效的清理规则版本"));
        return toVersionDto(active);
    }

    @Transactional(readOnly = true)
    public List<RuleVersionDto> listVersions() {
        return versionRepo.findAllByOrderByVersionNumberDesc().stream()
            .map(this::toVersionDto)
            .toList();
    }

    @Transactional(readOnly = true)
    public RuleVersionDto getVersion(Long id) {
        RuleVersion v = versionRepo.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RULE_NOT_FOUND", "规则版本不存在"));
        return toVersionDto(v);
    }

    @Transactional(readOnly = true)
    public List<RuleDraftDto> listDrafts() {
        return draftRepo.findAllByOrderByUpdatedAtDesc().stream()
            .map(this::toDraftDto)
            .toList();
    }

    @Transactional
    public RuleDraftDto createDraft(AuthPrincipal actor, SaveDraftRequest req) {
        validateRuleItems(req.items());
        RuleVersion active = versionRepo.findByActiveTrue()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ACTIVE_RULE", "尚无生效的清理规则版本"));
        if (!req.baseVersionNumber().equals(active.getVersionNumber())) {
            throw new ApiException(HttpStatus.CONFLICT, "STALE_BASE_VERSION",
                "当前生效规则已更新至 v" + active.getVersionNumber() + "，请刷新后重新编辑草稿");
        }
        RuleDraft draft = new RuleDraft();
        draft.setBaseVersionNumber(req.baseVersionNumber());
        draft.setUpdatedByUserId(actor.userId());
        draft.setUpdatedByUsername(actor.username());
        draft.setUpdatedAt(Instant.now());
        draft.setItemsJson(writeItems(req.items()));
        draftRepo.save(draft);
        return toDraftDto(draft);
    }

    @Transactional
    public RuleDraftDto updateDraft(AuthPrincipal actor, Long draftId, SaveDraftRequest req) {
        RuleDraft draft = draftRepo.findById(draftId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DRAFT_NOT_FOUND", "规则草稿不存在"));
        validateRuleItems(req.items());
        draft.setBaseVersionNumber(req.baseVersionNumber());
        draft.setUpdatedByUserId(actor.userId());
        draft.setUpdatedByUsername(actor.username());
        draft.setUpdatedAt(Instant.now());
        draft.setItemsJson(writeItems(req.items()));
        draftRepo.save(draft);
        return toDraftDto(draft);
    }

    @Transactional
    public synchronized RuleVersionDto publishDraft(AuthPrincipal actor, Long draftId, PublishRuleRequest req) {
        RuleDraft draft = draftRepo.findById(draftId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DRAFT_NOT_FOUND", "规则草稿不存在"));
        List<RuleItemDto> items = readItems(draft.getItemsJson());
        validateRuleItems(items);

        RuleVersion active = versionRepo.findByActiveTrue()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ACTIVE_RULE", "尚无生效规则版本"));
        if (draft.getBaseVersionNumber() != active.getVersionNumber()) {
            throw new ApiException(HttpStatus.CONFLICT, "RULE_VERSION_CONFLICT",
                "检测到并发发布冲突：草稿基准版本 v" + draft.getBaseVersionNumber()
                    + " 已落后于当前生效版本 v" + active.getVersionNumber() + "，请刷新后合并再发布");
        }

        RuleVersion newVersion = createNewActiveVersion(active, items, actor, req.reason().trim(), null);
        draftRepo.delete(draft);

        auditService.recordInTx(
            "OPERATION", actor, "RULE_PUBLISHED", "RULE_VERSION", "v" + newVersion.getVersionNumber(),
            "SUCCESS", "发布规则版本 v" + newVersion.getVersionNumber() + " · 理由: " + req.reason().trim()
        );
        return toVersionDto(newVersion);
    }

    @Transactional
    public synchronized RuleVersionDto rollbackToVersion(AuthPrincipal actor, Long targetVersionId, RollbackRuleRequest req) {
        RuleVersion target = versionRepo.findById(targetVersionId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RULE_NOT_FOUND", "目标历史规则版本不存在"));
        RuleVersion active = versionRepo.findByActiveTrue()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ACTIVE_RULE", "尚无生效规则版本"));

        List<RuleItemDto> copiedItems = target.getItems().stream()
            .map(i -> new RuleItemDto(i.getFieldKey(), i.getFieldLabel(), i.getFormats(), i.getRiskLevel(), i.isEnabled(), i.isDefaultClean(), i.getSortOrder()))
            .toList();

        RuleVersion newVersion = createNewActiveVersion(active, copiedItems, actor, req.reason().trim(), target.getVersionNumber());
        auditService.recordInTx(
            "OPERATION", actor, "RULE_ROLLED_BACK", "RULE_VERSION", "v" + newVersion.getVersionNumber(),
            "SUCCESS", "基于 v" + target.getVersionNumber() + " 回滚发布 v" + newVersion.getVersionNumber() + " · 理由: " + req.reason().trim()
        );
        return toVersionDto(newVersion);
    }

    private RuleVersion createNewActiveVersion(
        RuleVersion currentActive,
        List<RuleItemDto> itemDtos,
        AuthPrincipal actor,
        String reason,
        Integer sourceVersionNumber
    ) {
        currentActive.setActive(false);
        versionRepo.save(currentActive);

        int nextNumber = versionRepo.findTopByOrderByVersionNumberDesc()
            .map(v -> v.getVersionNumber() + 1)
            .orElse(1);

        RuleVersion nv = new RuleVersion();
        nv.setVersionNumber(nextNumber);
        nv.setActive(true);
        nv.setPublishedByUserId(actor.userId());
        nv.setPublishedByUsername(actor.username());
        nv.setPublishReason(reason);
        nv.setSourceVersionNumber(sourceVersionNumber);
        nv.setPublishedAt(Instant.now());

        List<RuleItem> entities = new ArrayList<>();
        int idx = 1;
        for (RuleItemDto dto : itemDtos) {
            RuleItem item = new RuleItem();
            item.setRuleVersion(nv);
            item.setFieldKey(dto.fieldKey().trim().toLowerCase());
            item.setFieldLabel(dto.fieldLabel().trim());
            item.setFormats(normalizeFormats(dto.formats()));
            item.setRiskLevel(dto.riskLevel().trim().toUpperCase());
            item.setEnabled(dto.enabled());
            item.setDefaultClean(dto.enabled() && dto.defaultClean());
            item.setSortOrder(dto.sortOrder() > 0 ? dto.sortOrder() : idx);
            entities.add(item);
            idx++;
        }
        nv.setItems(entities);
        return versionRepo.save(nv);
    }

    public void validateRuleItems(List<RuleItemDto> items) {
        if (items == null || items.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_RULES", "规则项不能为空");
        }
        Set<String> seen = new HashSet<>();
        int enabledCount = 0;
        for (RuleItemDto item : items) {
            String key = item.fieldKey() == null ? "" : item.fieldKey().trim().toLowerCase();
            if (!ALLOWED_FIELD_FORMATS.containsKey(key)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD_KEY", "不支持的规则字段: " + key);
            }
            if (!seen.add(key)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_FIELD_KEY", "存在重复的规则字段: " + key);
            }
            String risk = item.riskLevel() == null ? "" : item.riskLevel().trim().toUpperCase();
            if (!VALID_RISKS.contains(risk)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RISK_LEVEL", "无效的风险等级: " + risk);
            }
            Set<String> allowed = ALLOWED_FIELD_FORMATS.get(key);
            String[] formats = item.formats() == null ? new String[0] : item.formats().split(",");
            if (formats.length == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FORMATS", "字段 " + key + " 至少需指定一种格式");
            }
            for (String rawFmt : formats) {
                String fmt = rawFmt.trim().toUpperCase();
                if (!allowed.contains(fmt)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "FORMAT_MISMATCH",
                        "字段 " + key + " 不适用于格式 " + fmt + "（支持: " + String.join(",", allowed) + "）");
                }
            }
            if (item.enabled()) enabledCount++;
        }
        if (enabledCount == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ALL_RULES_DISABLED", "至少需要启用一项检测规则，不能全部关闭");
        }
    }

    private String normalizeFormats(String formats) {
        return Arrays.stream(formats.split(","))
            .map(s -> s.trim().toUpperCase())
            .filter(s -> !s.isEmpty())
            .distinct()
            .reduce((a, b) -> a + "," + b)
            .orElse("");
    }

    private String writeItems(List<RuleItemDto> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SERIALIZE_ERROR", "规则序列化失败");
        }
    }

    private List<RuleItemDto> readItems(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DESERIALIZE_ERROR", "规则草稿解析失败");
        }
    }

    public RuleVersionDto toVersionDto(RuleVersion v) {
        List<RuleItemDto> items = v.getItems().stream()
            .map(i -> new RuleItemDto(
                i.getFieldKey(), i.getFieldLabel(), i.getFormats(),
                i.getRiskLevel(), i.isEnabled(), i.isDefaultClean(), i.getSortOrder()
            ))
            .toList();
        return new RuleVersionDto(
            v.getId(), v.getVersionNumber(), v.isActive(),
            v.getPublishedByUsername(), v.getPublishReason(),
            v.getSourceVersionNumber(), v.getPublishedAt(), items
        );
    }

    private RuleDraftDto toDraftDto(RuleDraft d) {
        return new RuleDraftDto(
            d.getId(), d.getBaseVersionNumber(), d.getUpdatedByUsername(),
            d.getUpdatedAt(), readItems(d.getItemsJson())
        );
    }
}

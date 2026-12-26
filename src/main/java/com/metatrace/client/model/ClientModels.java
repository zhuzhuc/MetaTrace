package com.metatrace.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

public final class ClientModels {
    private ClientModels() {}

    public record MetadataEntry(
        String fieldKey,
        String fieldLabel,
        String rawValue,
        String maskedValue,
        List<String> locations,
        String riskLevel // HIGH, MEDIUM, LOW
    ) {}

    public record ScanResult(
        Path path,
        String fileFormat, // DOCX, XLSX, PPTX, PDF, JPEG
        String sha256,
        int ruleVersionNumber,
        List<MetadataEntry> entries,
        List<String> disabledRuleLabels
    ) {
        public String highestRisk() {
            int max = 0;
            for (MetadataEntry e : entries) {
                max = Math.max(max, riskRank(e.riskLevel()));
            }
            return rankToRisk(max);
        }
    }

    public record DiffEntry(
        String fieldKey,
        String fieldLabel,
        String riskLevel,
        List<String> locations,
        String beforeRaw,
        String beforeMasked,
        String afterRaw,
        String afterMasked,
        String state // CLEANED, KEPT, RESIDUAL
    ) {}

    public record CleanResult(
        Path originalPath,
        Path outputPath,
        ScanResult beforeScan,
        ScanResult afterScan,
        Set<String> requestedRemoveKeys,
        List<DiffEntry> diffs,
        String cleanOutcome // CLEANED, PARTIAL
    ) {
        public long cleanedCount() {
            return diffs.stream().filter(d -> "CLEANED".equals(d.state())).count();
        }
        public long keptCount() {
            return diffs.stream().filter(d -> "KEPT".equals(d.state())).count();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuleField(
        String fieldKey,
        String fieldLabel,
        String formats,
        String riskLevel,
        boolean enabled,
        boolean defaultClean,
        int sortOrder
    ) {
        public boolean appliesTo(String format) {
            if (formats == null || format == null) return false;
            for (String f : formats.split(",")) {
                if (f.trim().equalsIgnoreCase(format)) return true;
            }
            return false;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuleSet(
        int versionNumber,
        String publishedByUsername,
        String publishReason,
        List<RuleField> items
    ) {
        public static RuleSet builtInDefault() {
            return new RuleSet(1, "local-builtin", "本机内置默认清理规则", List.of(
                new RuleField("gps", "GPS 坐标", "JPEG,PNG", "HIGH", true, true, 1),
                new RuleField("machine_name", "计算机名", "DOCX,XLSX,PPTX", "HIGH", true, true, 2),
                new RuleField("author", "作者", "DOCX,XLSX,PPTX,PDF,JPEG,PNG", "MEDIUM", true, true, 3),
                new RuleField("last_modified_by", "最后修改者", "DOCX,XLSX,PPTX", "MEDIUM", true, true, 4),
                new RuleField("company", "所属公司", "DOCX,XLSX,PPTX", "MEDIUM", true, true, 5),
                new RuleField("device_model", "设备型号", "JPEG,PNG", "MEDIUM", true, true, 6),
                new RuleField("camera_make", "相机厂商", "JPEG,PNG", "LOW", true, true, 7),
                new RuleField("capture_time", "拍摄时间", "JPEG,PNG", "LOW", true, true, 8),
                new RuleField("software", "生成软件", "PDF,DOCX,XLSX,PPTX,PNG", "LOW", true, false, 9),
                new RuleField("created_time", "创建时间", "DOCX,XLSX,PPTX,PDF,PNG", "LOW", true, false, 10)
            ));
        }

        public Optional<RuleField> find(String fieldKey) {
            return items.stream().filter(i -> i.fieldKey().equalsIgnoreCase(fieldKey)).findFirst();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserInfo(
        Long id,
        String username,
        String displayName,
        String roleCode,
        String roleName,
        String dataScope,
        boolean mustChangePassword,
        List<String> permissions
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LoginResponse(
        String accessToken,
        String refreshToken,
        long expiresInSeconds,
        UserInfo user
    ) {}

    public record SummaryGroup(
        String fileFormat,
        String detectStatus,
        String cleanOutcome,
        String riskBefore,
        String riskAfter,
        String errorCode,
        int fileCount
    ) {}

    public record FieldStat(
        String fieldKey,
        String fieldLabel,
        int hitCount,
        int cleanedCount,
        int residualCount
    ) {}

    /**
     * Strict whitelisted desensitized task summary payload.
     * Contains ZERO filenames, paths, hashes, or raw metadata values.
     */
    public record TaskReportPayload(
        String taskUuid,
        int ruleVersionNumber,
        Instant startedAt,
        Instant completedAt,
        List<SummaryGroup> summaryItems,
        List<FieldStat> fieldStats
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record QueuedSyncItem(
        String taskUuid,
        Long accountId,
        String username,
        String status, // PENDING, SYNCING, SYNCED, FAILED
        String lastError,
        Instant createdAt,
        TaskReportPayload payload
    ) {}

    public static int riskRank(String risk) {
        if (risk == null) return 0;
        return switch (risk.toUpperCase(Locale.ROOT)) {
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            case "LOW" -> 1;
            default -> 0;
        };
    }

    public static String rankToRisk(int rank) {
        return switch (rank) {
            case 3 -> "HIGH";
            case 2 -> "MEDIUM";
            case 1 -> "LOW";
            default -> "NONE";
        };
    }

    public static String riskZh(String risk) {
        if (risk == null) return "无风险";
        return switch (risk.toUpperCase(Locale.ROOT)) {
            case "HIGH" -> "高风险";
            case "MEDIUM" -> "中风险";
            case "LOW" -> "低风险";
            default -> "未命中";
        };
    }

    public static String maskValue(String fieldKey, String raw) {
        if (raw == null || raw.isBlank()) return "—";
        String s = raw.trim();
        if ("gps".equals(fieldKey)) {
            // Keep degree hint only, hide minutes/seconds/precision
            return s.replaceAll("(\\d+)\\.\\d+", "$1.••");
        }
        if (s.length() <= 1) return "•";
        if (s.length() <= 3) return s.charAt(0) + "••";
        if (s.length() <= 6) return s.substring(0, 2) + "•••";
        return s.substring(0, 3) + "••••" + s.substring(s.length() - 1);
    }
}

package com.metatrace.server.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

public final class TaskDtos {
    private TaskDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record SummaryGroupInput(
        @NotBlank String fileFormat,
        @NotBlank String detectStatus,
        @NotBlank String cleanOutcome,
        @NotBlank String riskBefore,
        @NotBlank String riskAfter,
        String errorCode,
        @Min(1) int fileCount
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record FieldStatInput(
        @NotBlank String fieldKey,
        @NotBlank String fieldLabel,
        @Min(0) int hitCount,
        @Min(0) int cleanedCount,
        @Min(0) int residualCount
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record TaskSubmitRequest(
        @NotBlank String taskUuid,
        @NotNull Integer ruleVersionNumber,
        @NotNull Instant startedAt,
        @NotNull Instant completedAt,
        @NotEmpty @Valid List<SummaryGroupInput> summaryItems,
        @Valid List<FieldStatInput> fieldStats
    ) {}

    public record SummaryGroupDto(
        String fileFormat,
        String detectStatus,
        String cleanOutcome,
        String riskBefore,
        String riskAfter,
        String errorCode,
        int fileCount
    ) {}

    public record FieldStatDto(
        String fieldKey,
        String fieldLabel,
        int hitCount,
        int cleanedCount,
        int residualCount
    ) {}

    public record TaskListItemDto(
        Long id,
        String taskUuid,
        String displayId,
        Long userId,
        String username,
        String userDisplayName,
        int ruleVersionNumber,
        String primaryFormat,
        String primaryRiskBefore,
        String primaryStatus,
        int totalFiles,
        int scannedFiles,
        int hitFiles,
        int cleanedFiles,
        int partialFiles,
        int untouchedFiles,
        int noHitFiles,
        int failedFiles,
        int skippedFiles,
        int highRiskBefore,
        int highRiskAfter,
        Instant startedAt,
        Instant completedAt
    ) {}

    public record TaskDetailDto(
        TaskListItemDto summary,
        int mediumRiskBefore,
        int lowRiskBefore,
        int mediumRiskAfter,
        int lowRiskAfter,
        List<SummaryGroupDto> summaryItems,
        List<FieldStatDto> fieldStats
    ) {}

    public record DailyTrendPoint(
        String date,
        int scanned,
        int hit,
        int cleaned,
        int residualHigh
    ) {}

    public record FieldDistItem(
        String fieldKey,
        String fieldLabel,
        int hitCount,
        int cleanedCount,
        int residualCount
    ) {}

    public record StatsResponse(
        int totalTasks,
        int scannedFiles,
        int hitFiles,
        int cleanedFiles,
        int partialFiles,
        int untouchedFiles,
        int failedFiles,
        int skippedFiles,
        int highRiskBefore,
        int mediumRiskBefore,
        int lowRiskBefore,
        int highRiskAfter,
        int mediumRiskAfter,
        int lowRiskAfter,
        Double cleanRate,
        List<DailyTrendPoint> trend,
        List<FieldDistItem> fieldDistribution
    ) {}

    public record AuditEventDto(
        Long id,
        String eventCategory,
        Long actorUserId,
        String actorUsername,
        String actorRole,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String reason,
        String requestId,
        String ipAddress,
        Instant createdAt
    ) {}

    public record AuditExportRequest(
        String category,
        String actor,
        String action,
        String outcome,
        Instant from,
        Instant to
    ) {}

    public record AuditOverviewDto(
        long totalEvents,
        long loginFailures,
        long tokenReuseAlerts,
        long authDeniedCount,
        long ruleChanges,
        long auditExports,
        long lockedUsersCount
    ) {}

    public record PageResponse<T>(
        List<T> items,
        long total,
        int page,
        int size,
        int totalPages
    ) {}
}

package com.metatrace.server.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class RuleDtos {
    private RuleDtos() {}

    public record RuleItemDto(
        @NotBlank String fieldKey,
        @NotBlank String fieldLabel,
        @NotBlank String formats,
        @NotBlank String riskLevel,
        boolean enabled,
        boolean defaultClean,
        int sortOrder
    ) {}

    public record RuleVersionDto(
        Long id,
        int versionNumber,
        boolean active,
        String publishedByUsername,
        String publishReason,
        Integer sourceVersionNumber,
        Instant publishedAt,
        List<RuleItemDto> items
    ) {}

    public record RuleDraftDto(
        Long id,
        int baseVersionNumber,
        String updatedByUsername,
        Instant updatedAt,
        List<RuleItemDto> items
    ) {}

    public record SaveDraftRequest(
        @NotNull Integer baseVersionNumber,
        @NotEmpty @Valid List<RuleItemDto> items
    ) {}

    public record PublishRuleRequest(
        @NotBlank(message = "请填写发布理由")
        @Size(max = 400) String reason
    ) {}

    public record RollbackRuleRequest(
        @NotBlank(message = "请填写回滚理由")
        @Size(max = 400) String reason
    ) {}
}

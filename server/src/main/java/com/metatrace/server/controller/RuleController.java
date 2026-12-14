package com.metatrace.server.controller;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.RuleDtos.*;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.AuditService;
import com.metatrace.server.service.RuleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/rules")
public class RuleController {
    private final RuleService ruleService;
    private final AuthGuard guard;
    private final AuditService auditService;

    public RuleController(RuleService ruleService, AuthGuard guard, AuditService auditService) {
        this.ruleService = ruleService;
        this.guard = guard;
        this.auditService = auditService;
    }

    @GetMapping("/active")
    public RuleVersionDto active() {
        guard.requirePermission("rule:read", "RULE_VERSION", "active");
        return ruleService.getActiveVersion();
    }

    @GetMapping("/versions")
    public List<RuleVersionDto> versions() {
        AuthPrincipal actor = guard.requirePermission("rule:read", "RULE_VERSION", "versions");
        // Regular users only see the currently active version; Admin and Auditor see published history
        if (!actor.isGlobalScope()) {
            return List.of(ruleService.getActiveVersion());
        }
        return ruleService.listVersions();
    }

    @GetMapping("/versions/{id}")
    public RuleVersionDto versionById(@PathVariable Long id) {
        AuthPrincipal actor = guard.requirePermission("rule:read", "RULE_VERSION", String.valueOf(id));
        RuleVersionDto v = ruleService.getVersion(id);
        if (!actor.isGlobalScope() && !v.active()) {
            auditService.recordDenied(actor, "AUTH_DENIED", "RULE_VERSION", String.valueOf(id), "普通用户无权查看历史规则版本");
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "普通用户仅可查看当前生效规则版本");
        }
        return v;
    }

    @GetMapping("/drafts")
    public List<RuleDraftDto> drafts() {
        guard.requirePermission("rule:publish", "RULE_DRAFT", "list");
        return ruleService.listDrafts();
    }

    @PostMapping("/drafts")
    public ResponseEntity<RuleDraftDto> createDraft(@Valid @RequestBody SaveDraftRequest req) {
        AuthPrincipal actor = guard.requirePermission("rule:publish", "RULE_DRAFT", "create");
        return ResponseEntity.status(HttpStatus.CREATED).body(ruleService.createDraft(actor, req));
    }

    @PutMapping("/drafts/{id}")
    public RuleDraftDto updateDraft(@PathVariable Long id, @Valid @RequestBody SaveDraftRequest req) {
        AuthPrincipal actor = guard.requirePermission("rule:publish", "RULE_DRAFT", String.valueOf(id));
        return ruleService.updateDraft(actor, id, req);
    }

    @PostMapping("/drafts/{id}/publish")
    public RuleVersionDto publish(@PathVariable Long id, @Valid @RequestBody PublishRuleRequest req) {
        AuthPrincipal actor = guard.requirePermission("rule:publish", "RULE_DRAFT", String.valueOf(id));
        return ruleService.publishDraft(actor, id, req);
    }

    @PostMapping("/versions/{id}/rollback")
    public RuleVersionDto rollback(@PathVariable Long id, @Valid @RequestBody RollbackRuleRequest req) {
        AuthPrincipal actor = guard.requirePermission("rule:publish", "RULE_VERSION", String.valueOf(id));
        return ruleService.rollbackToVersion(actor, id, req);
    }
}

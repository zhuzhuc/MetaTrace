package com.metatrace.server.controller;

import com.metatrace.server.dto.TaskDtos.*;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.TaskService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {
    private final TaskService taskService;
    private final AuthGuard guard;

    public AuditController(TaskService taskService, AuthGuard guard) {
        this.taskService = taskService;
        this.guard = guard;
    }

    @GetMapping("/overview")
    public AuditOverviewDto overview() {
        guard.requirePermission("audit:read", "AUDIT", "overview");
        return taskService.getAuditOverview();
    }

    @GetMapping("/events")
    public PageResponse<AuditEventDto> events(
        @RequestParam(required = false) String category,
        @RequestParam(required = false) String actor,
        @RequestParam(required = false) String action,
        @RequestParam(required = false) String outcome,
        @RequestParam(required = false) Long taskId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size
    ) {
        guard.requirePermission("audit:read", "AUDIT", "events");
        return taskService.listAuditEvents(category, actor, action, outcome, taskId, from, to, page, size);
    }

    @PostMapping("/exports")
    public ResponseEntity<byte[]> exportCsv(@RequestBody(required = false) AuditExportRequest req) {
        AuthPrincipal auditor = guard.requirePermission("audit:export", "AUDIT", "export");
        AuditExportRequest safeReq = req == null ? new AuditExportRequest(null, null, null, null, null, null) : req;
        String csv = taskService.exportAuditCsv(auditor, safeReq);
        String filename = "metatrace-audit-" + LocalDate.now() + ".csv";
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .body(csv.getBytes(StandardCharsets.UTF_8));
    }
}

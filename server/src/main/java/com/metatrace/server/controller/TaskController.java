package com.metatrace.server.controller;

import com.metatrace.server.dto.TaskDtos.*;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.TaskService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1")
public class TaskController {
    private final TaskService taskService;
    private final AuthGuard guard;

    public TaskController(TaskService taskService, AuthGuard guard) {
        this.taskService = taskService;
        this.guard = guard;
    }

    @PostMapping("/tasks")
    public ResponseEntity<TaskDetailDto> submit(
        @Valid @RequestBody TaskSubmitRequest req,
        @RequestHeader(value = "X-MetaTrace-Client", required = false) String clientHeader
    ) {
        AuthPrincipal actor = guard.requirePermission("task:create", "TASK", req.taskUuid());
        String clientType = "WEB".equalsIgnoreCase(clientHeader == null ? "" : clientHeader.trim()) ? "WEB" : "DESKTOP";
        TaskService.SubmitResult res = taskService.submitTask(actor, req, clientType);
        return ResponseEntity.status(res.created() ? HttpStatus.CREATED : HttpStatus.OK).body(res.detail());
    }

    @GetMapping("/tasks")
    public PageResponse<TaskListItemDto> list(
        @RequestParam(required = false) String username,
        @RequestParam(required = false) String q,
        @RequestParam(required = false) String format,
        @RequestParam(required = false) TaskService.Metric metric,
        @RequestParam(required = false) String risk,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) Integer ruleVersion,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        AuthPrincipal actor = guard.requirePermission("task:read", "TASK", "list");
        return taskService.listTasks(actor, username, q, format, metric == null ? null : metric.name(), risk, status, ruleVersion, from, to, page, size);
    }

    @GetMapping("/tasks/{id}")
    public TaskDetailDto detail(@PathVariable Long id) {
        AuthPrincipal actor = guard.requirePermission("task:read", "TASK", String.valueOf(id));
        return taskService.getTask(actor, id);
    }

    @GetMapping("/stats")
    public StatsResponse stats(
        @RequestParam(required = false) Integer days,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to
    ) {
        AuthPrincipal actor = guard.requirePermission("stats:read", "STATS", "overview");
        return taskService.getStats(actor, days, from, to);
    }
}

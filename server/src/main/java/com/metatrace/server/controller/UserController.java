package com.metatrace.server.controller;

import com.metatrace.server.dto.TaskDtos.PageResponse;
import com.metatrace.server.dto.UserDtos.*;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final UserService userService;
    private final AuthGuard guard;

    public UserController(UserService userService, AuthGuard guard) {
        this.userService = userService;
        this.guard = guard;
    }

    @GetMapping
    public PageResponse<UserSummaryDto> list(
        @RequestParam(required = false) String q,
        @RequestParam(required = false) String role,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        guard.requirePermission("user:manage", "USER", "list");
        return userService.listUsers(q, role, status, page, size);
    }

    @PostMapping
    public ResponseEntity<CredentialResultDto> create(@Valid @RequestBody CreateUserRequest req) {
        AuthPrincipal actor = guard.requirePermission("user:manage", "USER", req.username());
        return ResponseEntity.status(HttpStatus.CREATED).body(userService.createUser(actor, req));
    }

    @PatchMapping("/{id}/status")
    public UserSummaryDto updateStatus(@PathVariable Long id, @Valid @RequestBody UpdateStatusRequest req) {
        AuthPrincipal actor = guard.requirePermission("user:manage", "USER", String.valueOf(id));
        return userService.updateStatus(actor, id, req);
    }

    @PatchMapping("/{id}/role")
    public UserSummaryDto updateRole(@PathVariable Long id, @Valid @RequestBody UpdateRoleRequest req) {
        AuthPrincipal actor = guard.requirePermission("role:assign", "USER", String.valueOf(id));
        return userService.updateRole(actor, id, req);
    }

    @PostMapping("/{id}/reset-password")
    public CredentialResultDto resetPassword(@PathVariable Long id, @Valid @RequestBody ResetPasswordRequest req) {
        AuthPrincipal actor = guard.requirePermission("user:manage", "USER", String.valueOf(id));
        return userService.resetPassword(actor, id, req);
    }
}

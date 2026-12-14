package com.metatrace.server.controller;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.UserDtos.PermissionDto;
import com.metatrace.server.dto.UserDtos.RoleDto;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.AuditService;
import com.metatrace.server.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/roles")
public class RoleController {
    private final UserService userService;
    private final AuthGuard guard;
    private final AuditService auditService;

    public RoleController(UserService userService, AuthGuard guard, AuditService auditService) {
        this.userService = userService;
        this.guard = guard;
        this.auditService = auditService;
    }

    @GetMapping
    public List<RoleDto> listRoles() {
        requireRoleView("list");
        return userService.listRoles();
    }

    @GetMapping("/{id}/permissions")
    public List<PermissionDto> getRolePermissions(@PathVariable Long id) {
        requireRoleView(String.valueOf(id));
        return userService.getRolePermissions(id);
    }

    private void requireRoleView(String targetId) {
        AuthPrincipal actor = guard.current();
        if (!actor.hasPermission("role:assign") && !actor.hasPermission("role:read")) {
            auditService.recordDenied(actor, "AUTH_DENIED", "ROLE", targetId, "缺少角色权限查看权限");
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "当前角色无权查看角色权限表");
        }
    }
}

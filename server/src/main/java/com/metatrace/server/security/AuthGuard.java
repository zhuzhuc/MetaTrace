package com.metatrace.server.security;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AuthGuard {
    private final AuditService auditService;

    public AuthGuard(AuditService auditService) {
        this.auditService = auditService;
    }

    public AuthPrincipal current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthPrincipal principal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "请先登录");
        }
        return principal;
    }

    public AuthPrincipal requirePermission(String permission, String targetType, String targetId) {
        AuthPrincipal principal = current();
        if (!principal.hasPermission(permission)) {
            auditService.recordDenied(principal, "AUTH_DENIED", targetType, targetId, "缺少权限: " + permission);
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "当前角色无权执行该操作");
        }
        return principal;
    }
}

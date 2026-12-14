package com.metatrace.server.security;

import java.util.Set;

public record AuthPrincipal(
    Long userId,
    String username,
    String displayName,
    String roleCode,
    String roleName,
    String dataScope,
    String sessionId,
    boolean mustChangePassword,
    Set<String> permissions
) {
    public boolean hasPermission(String code) {
        return permissions.contains(code);
    }

    public boolean isGlobalScope() {
        return "ALL".equals(dataScope) || "ALL_READONLY".equals(dataScope);
    }
}

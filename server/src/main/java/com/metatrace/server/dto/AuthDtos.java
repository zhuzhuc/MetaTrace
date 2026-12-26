package com.metatrace.server.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginRequest(
        @NotBlank(message = "请输入用户名") String username,
        @NotBlank(message = "请输入密码") String password,
        String clientType
    ) {}

    public record RefreshRequest(String refreshToken) {}

    public record ChangePasswordRequest(
        @NotBlank(message = "请输入当前密码") String currentPassword,
        @NotBlank(message = "请输入新密码")
        @Size(min = 8, max = 64, message = "新密码长度需在 8 到 64 位之间") String newPassword
    ) {}

    public record UpdateProfileRequest(
        @NotBlank(message = "显示名称不能为空")
        @Size(max = 64, message = "显示名称最长 64 字符") String displayName,
        @Size(max = 128, message = "邮箱最长 128 字符") String email,
        @Size(max = 64, message = "部门最长 64 字符") String department
    ) {}

    public record UserProfileDto(
        Long id,
        String username,
        String displayName,
        String email,
        String department,
        String roleCode,
        String roleName,
        String dataScope,
        String homeRoute,
        String status,
        boolean mustChangePassword,
        Instant lastLoginAt,
        Instant createdAt,
        List<String> permissions
    ) {}

    public record AuthTokenResponse(
        String accessToken,
        String refreshToken,
        long expiresInSeconds,
        UserProfileDto user
    ) {}

    public record SessionItemDto(
        String id,
        String clientType,
        String ipAddress,
        String userAgent,
        Instant createdAt,
        Instant lastActiveAt,
        Instant expiresAt,
        boolean current
    ) {}
}

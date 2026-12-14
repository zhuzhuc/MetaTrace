package com.metatrace.server.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class UserDtos {
    private UserDtos() {}

    public record CreateUserRequest(
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9._-]{3,32}$", message = "用户名需为 3-32 位字母、数字或 ._-")
        String username,
        @NotBlank(message = "姓名不能为空")
        @Size(max = 64) String displayName,
        @NotBlank(message = "请选择角色") String roleCode,
        @Size(max = 128) String email,
        @Size(max = 64) String department,
        @NotBlank(message = "请填写创建原因")
        @Size(max = 300) String reason
    ) {}

    public record UpdateStatusRequest(
        @NotBlank(message = "请指定操作类型") String action, // ENABLE, DISABLE, UNLOCK
        @NotBlank(message = "请填写操作理由")
        @Size(max = 300) String reason
    ) {}

    public record UpdateRoleRequest(
        @NotBlank(message = "请选择目标角色") String roleCode,
        @NotBlank(message = "请填写角色变更理由")
        @Size(max = 300) String reason
    ) {}

    public record ResetPasswordRequest(
        @NotBlank(message = "请填写重置密码理由")
        @Size(max = 300) String reason
    ) {}

    public record UserSummaryDto(
        Long id,
        String username,
        String displayName,
        String email,
        String department,
        String roleCode,
        String roleName,
        String status,
        boolean locked,
        Instant lockedUntil,
        int failedAttempts,
        boolean mustChangePassword,
        Instant lastLoginAt,
        Instant createdAt
    ) {}

    public record CredentialResultDto(
        UserSummaryDto user,
        String initialPassword,
        Instant expiresAt,
        String notice
    ) {}

    public record PermissionDto(
        String code,
        String name,
        String category,
        String description
    ) {}

    public record RoleDto(
        Long id,
        String code,
        String name,
        String description,
        String homeRoute,
        String dataScope,
        List<PermissionDto> permissions
    ) {}
}

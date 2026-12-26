package com.metatrace.server.service;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.TaskDtos.PageResponse;
import com.metatrace.server.dto.UserDtos.*;
import com.metatrace.server.entity.Role;
import com.metatrace.server.entity.User;
import com.metatrace.server.repository.RoleRepository;
import com.metatrace.server.repository.UserRepository;
import com.metatrace.server.repository.UserSessionRepository;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.security.SecurityProperties;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class UserService {
    private static final String PWD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789@#%!";
    private final SecureRandom random = new SecureRandom();

    private final UserRepository userRepo;
    private final RoleRepository roleRepo;
    private final UserSessionRepository sessionRepo;
    private final PasswordEncoder passwordEncoder;
    private final SecurityProperties props;
    private final AuditService auditService;

    public UserService(
        UserRepository userRepo,
        RoleRepository roleRepo,
        UserSessionRepository sessionRepo,
        PasswordEncoder passwordEncoder,
        SecurityProperties props,
        AuditService auditService
    ) {
        this.userRepo = userRepo;
        this.roleRepo = roleRepo;
        this.sessionRepo = sessionRepo;
        this.passwordEncoder = passwordEncoder;
        this.props = props;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserSummaryDto> listUsers(String q, String roleCode, String status, int page, int size) {
        String normQ = blankToNull(q);
        String normRole = blankToNull(roleCode);
        String normStatus = blankToNull(status);
        Page<User> p = userRepo.search(normQ, normRole, normStatus, PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size))));
        return new PageResponse<>(
            p.getContent().stream().map(this::toSummary).toList(),
            p.getTotalElements(),
            p.getNumber(),
            p.getSize(),
            p.getTotalPages()
        );
    }

    @Transactional
    public CredentialResultDto createUser(AuthPrincipal actor, CreateUserRequest req) {
        String username = req.username().trim();
        if (userRepo.existsByUsernameIgnoreCase(username)) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "用户名已存在且不可复用");
        }
        Role role = roleRepo.findByCode(req.roleCode().trim().toUpperCase())
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "无效的角色标识"));

        String rawPwd = generateTempPassword();
        Instant expiresAt = Instant.now().plus(props.getTempPasswordMinutes(), ChronoUnit.MINUTES);

        User user = new User();
        user.setUsername(username);
        user.setDisplayName(req.displayName().trim());
        user.setEmail(blankToNull(req.email()));
        user.setDepartment(blankToNull(req.department()));
        user.setRole(role);
        user.setStatus("ACTIVE");
        user.setPasswordHash(passwordEncoder.encode(rawPwd));
        user.setMustChangePassword(true);
        user.setTempPasswordExpiresAt(expiresAt);
        userRepo.save(user);

        auditService.recordInTx(
            "OPERATION", actor, "USER_CREATED", "USER", String.valueOf(user.getId()),
            "SUCCESS", "创建账号 " + username + " (" + role.getCode() + ") · 原因: " + req.reason().trim()
        );

        return new CredentialResultDto(
            toSummary(user),
            rawPwd,
            expiresAt,
            "初始密码仅显示一次，30 分钟内有效，首次登录需强制修改密码。"
        );
    }

    @Transactional
    public UserSummaryDto updateStatus(AuthPrincipal actor, Long targetId, UpdateStatusRequest req) {
        User target = userRepo.findById(targetId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在"));

        String action = req.action().trim().toUpperCase();
        String reason = req.reason().trim();

        switch (action) {
            case "DISABLE" -> {
                if (target.getId().equals(actor.userId())) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_DISABLE_FORBIDDEN", "禁止管理员停用自身账号");
                }
                if ("ADMIN".equals(target.getRole().getCode()) && target.isActive()
                    && userRepo.findActiveByRoleCodeForUpdate("ADMIN").size() <= 1) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "LAST_ADMIN_FORBIDDEN", "不得停用最后一位可用管理员");
                }
                target.setStatus("DISABLED");
                userRepo.save(target);
                sessionRepo.revokeAllByUserId(target.getId(), Instant.now());
                auditService.recordInTx("OPERATION", actor, "USER_STATUS_CHANGED", "USER", String.valueOf(target.getId()),
                    "SUCCESS", "停用账号 " + target.getUsername() + " · 原因: " + reason);
            }
            case "ENABLE" -> {
                target.setStatus("ACTIVE");
                target.setFailedAttempts(0);
                target.setLockedUntil(null);
                userRepo.save(target);
                auditService.recordInTx("OPERATION", actor, "USER_STATUS_CHANGED", "USER", String.valueOf(target.getId()),
                    "SUCCESS", "启用账号 " + target.getUsername() + " · 原因: " + reason);
            }
            case "UNLOCK" -> {
                if (!target.isActive()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "DISABLED_CANNOT_UNLOCK", "已停用账号不能通过解锁恢复启用");
                }
                target.setFailedAttempts(0);
                target.setLockedUntil(null);
                userRepo.save(target);
                auditService.recordInTx("OPERATION", actor, "USER_UNLOCKED", "USER", String.valueOf(target.getId()),
                    "SUCCESS", "解锁账号 " + target.getUsername() + " · 原因: " + reason);
            }
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "不支持的状态操作: " + action);
        }

        return toSummary(target);
    }

    @Transactional
    public UserSummaryDto updateRole(AuthPrincipal actor, Long targetId, UpdateRoleRequest req) {
        User target = userRepo.findById(targetId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在"));

        if (target.getId().equals(actor.userId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_ROLE_FORBIDDEN", "禁止管理员修改自身角色");
        }

        Role newRole = roleRepo.findByCode(req.roleCode().trim().toUpperCase())
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "无效的角色标识"));

        String oldRole = target.getRole().getCode();
        if ("ADMIN".equals(oldRole) && !"ADMIN".equals(newRole.getCode()) && target.isActive()
            && userRepo.findActiveByRoleCodeForUpdate("ADMIN").size() <= 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LAST_ADMIN_FORBIDDEN", "不得降级最后一位可用管理员");
        }

        target.setRole(newRole);
        userRepo.save(target);
        sessionRepo.revokeAllByUserId(target.getId(), Instant.now());

        auditService.recordInTx(
            "OPERATION", actor, "USER_ROLE_CHANGED", "USER", String.valueOf(target.getId()),
            "SUCCESS", "角色变更 " + target.getUsername() + ": " + oldRole + " -> " + newRole.getCode() + " · 原因: " + req.reason().trim()
        );
        return toSummary(target);
    }

    @Transactional
    public CredentialResultDto resetPassword(AuthPrincipal actor, Long targetId, ResetPasswordRequest req) {
        User target = userRepo.findById(targetId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在"));

        if (target.getId().equals(actor.userId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_RESET_FORBIDDEN", "请通过个人中心修改本人密码");
        }

        String rawPwd = generateTempPassword();
        Instant expiresAt = Instant.now().plus(props.getTempPasswordMinutes(), ChronoUnit.MINUTES);

        target.setPasswordHash(passwordEncoder.encode(rawPwd));
        target.setMustChangePassword(true);
        target.setTempPasswordExpiresAt(expiresAt);
        target.setFailedAttempts(0);
        target.setLockedUntil(null);
        userRepo.save(target);
        sessionRepo.revokeAllByUserId(target.getId(), Instant.now());

        auditService.recordInTx(
            "OPERATION", actor, "USER_PASSWORD_RESET", "USER", String.valueOf(target.getId()),
            "SUCCESS", "重置账号 " + target.getUsername() + " 密码并撤销全部会话 · 原因: " + req.reason().trim()
        );

        return new CredentialResultDto(
            toSummary(target),
            rawPwd,
            expiresAt,
            "临时密码仅显示一次，30 分钟内有效，该账号旧会话已全部失效。"
        );
    }

    @Transactional(readOnly = true)
    public List<RoleDto> listRoles() {
        return roleRepo.findAll().stream()
            .map(this::toRoleDto)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<PermissionDto> getRolePermissions(Long roleId) {
        Role role = roleRepo.findById(roleId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ROLE_NOT_FOUND", "角色不存在"));
        return role.getPermissions().stream()
            .map(p -> new PermissionDto(p.getCode(), p.getName(), p.getCategory(), p.getDescription()))
            .toList();
    }

    private RoleDto toRoleDto(Role role) {
        return new RoleDto(
            role.getId(),
            role.getCode(),
            role.getName(),
            role.getDescription(),
            role.getHomeRoute(),
            role.getDataScope(),
            role.getPermissions().stream()
                .map(p -> new PermissionDto(p.getCode(), p.getName(), p.getCategory(), p.getDescription()))
                .toList()
        );
    }

    private UserSummaryDto toSummary(User u) {
        return new UserSummaryDto(
            u.getId(),
            u.getUsername(),
            u.getDisplayName(),
            u.getEmail(),
            u.getDepartment(),
            u.getRole().getCode(),
            u.getRole().getName(),
            u.getStatus(),
            u.isLockedNow(),
            u.getLockedUntil(),
            u.getFailedAttempts(),
            u.isMustChangePassword(),
            u.getLastLoginAt(),
            u.getCreatedAt()
        );
    }

    private String generateTempPassword() {
        StringBuilder sb = new StringBuilder("Mt");
        sb.append(10 + random.nextInt(89));
        for (int i = 0; i < 8; i++) {
            sb.append(PWD_CHARS.charAt(random.nextInt(PWD_CHARS.length())));
        }
        return sb.toString();
    }

    private String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

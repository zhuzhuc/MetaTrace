package com.metatrace.server.service;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.AuthDtos.*;
import com.metatrace.server.entity.Permission;
import com.metatrace.server.entity.User;
import com.metatrace.server.entity.UserSession;
import com.metatrace.server.repository.UserRepository;
import com.metatrace.server.repository.UserSessionRepository;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.security.JwtService;
import com.metatrace.server.security.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {
    private static final String GENERIC_LOGIN_ERROR = "用户名或密码错误，或账号当前不可用";

    private final UserRepository userRepo;
    private final UserSessionRepository sessionRepo;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final SecurityProperties props;
    private final AuditService auditService;

    public AuthService(
        UserRepository userRepo,
        UserSessionRepository sessionRepo,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        SecurityProperties props,
        AuditService auditService
    ) {
        this.userRepo = userRepo;
        this.sessionRepo = sessionRepo;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.props = props;
        this.auditService = auditService;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse login(LoginRequest req, HttpServletRequest httpReq) {
        String username = req.username() == null ? "" : req.username().trim();
        String clientType = normalizeClientType(req.clientType());

        Optional<User> userOpt = userRepo.findByUsernameIgnoreCase(username);
        if (userOpt.isEmpty()) {
            auditService.recordNewTx("LOGIN", null, username, "ANONYMOUS", "LOGIN_FAILED", "SESSION", null, "FAILURE", "账号不存在");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", GENERIC_LOGIN_ERROR);
        }

        User user = userOpt.get();
        Instant now = Instant.now();

        if (!user.isActive()) {
            auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_FAILED", "SESSION", null, "FAILURE", "账号已停用");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", GENERIC_LOGIN_ERROR);
        }

        if (user.isLockedNow()) {
            auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_FAILED", "SESSION", null, "FAILURE", "账号已临时锁定");
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "密码连续输错次数过多，账号已临时锁定，请稍后再试或联系管理员解锁");
        }

        if (user.isMustChangePassword() && user.getTempPasswordExpiresAt() != null && user.getTempPasswordExpiresAt().isBefore(now)) {
            auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_FAILED", "SESSION", null, "FAILURE", "临时凭据已过期");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TEMP_PASSWORD_EXPIRED", "初始或重置密码已过期，请联系管理员重新重置");
        }

        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            int attempts = user.getFailedAttempts() + 1;
            user.setFailedAttempts(attempts);
            if (attempts >= props.getMaxFailedAttempts()) {
                user.setLockedUntil(now.plus(props.getLockoutMinutes(), ChronoUnit.MINUTES));
            }
            userRepo.save(user);
            auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_FAILED", "SESSION", null, "FAILURE", "密码错误(" + attempts + ")");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", GENERIC_LOGIN_ERROR);
        }

        // Auditors cannot login to desktop client for task submission
        if ("DESKTOP".equals(clientType) && "AUDITOR".equals(user.getRole().getCode())) {
            auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_FAILED", "SESSION", null, "DENIED", "审计员不允许登录桌面端执行任务");
            throw new ApiException(HttpStatus.FORBIDDEN, "DESKTOP_FORBIDDEN", "审计员账号仅限登录 Web 管理平台，不支持桌面清理客户端");
        }

        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);
        userRepo.save(user);

        String sessionId = UUID.randomUUID().toString();
        String refreshToken = jwtService.generateRefreshToken();
        UserSession session = new UserSession();
        session.setId(sessionId);
        session.setUserId(user.getId());
        session.setClientType(clientType);
        session.setRefreshTokenHash(jwtService.hashToken(refreshToken));
        session.setExpiresAt(now.plus(props.getRefreshTokenDays(), ChronoUnit.DAYS));
        session.setCreatedAt(now);
        session.setLastActiveAt(now);
        if (httpReq != null) {
            session.setIpAddress(AuditService.extractIp(httpReq));
            String ua = httpReq.getHeader("User-Agent");
            session.setUserAgent(ua != null && ua.length() > 240 ? ua.substring(0, 240) : ua);
        }
        sessionRepo.save(session);

        String accessToken = jwtService.createAccessToken(user, sessionId, clientType);
        auditService.recordNewTx("LOGIN", user.getId(), user.getUsername(), user.getRole().getCode(), "LOGIN_SUCCESS", "SESSION", sessionId, "SUCCESS", "客户端类型: " + clientType);

        return new AuthTokenResponse(accessToken, refreshToken, props.getAccessTokenMinutes() * 60, toProfile(user));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_MISSING", "缺少刷新令牌");
        }
        String hash = jwtService.hashToken(rawRefreshToken.trim());
        Instant now = Instant.now();

        // Check reuse of rotated refresh token!
        Optional<UserSession> reused = sessionRepo.findByPreviousRefreshTokenHash(hash);
        if (reused.isPresent()) {
            UserSession s = reused.get();
            s.setRevoked(true);
            s.setRevokedAt(now);
            sessionRepo.save(s);
            Optional<User> u = userRepo.findById(s.getUserId());
            auditService.recordNewTx(
                "LOGIN",
                s.getUserId(),
                u.map(User::getUsername).orElse("unknown"),
                u.map(x -> x.getRole().getCode()).orElse("UNKNOWN"),
                "TOKEN_REUSE_DETECTED",
                "SESSION",
                s.getId(),
                "DENIED",
                "检测到已轮换刷新令牌被重复使用，已撤销会话"
            );
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TOKEN_REUSE", "检测到异常会话续期，会话已撤销，请重新登录");
        }

        UserSession session = sessionRepo.findByRefreshTokenHash(hash)
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_INVALID", "刷新令牌无效或已过期"));

        if (session.isRevoked() || session.getExpiresAt().isBefore(now)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "会话已过期或已撤销，请重新登录");
        }

        User user = userRepo.findById(session.getUserId())
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_NOT_FOUND", "账号不存在"));

        if (!user.isActive() || user.isLockedNow()) {
            session.setRevoked(true);
            session.setRevokedAt(now);
            sessionRepo.save(session);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_UNAVAILABLE", "账号已停用或锁定");
        }

        // Rotate refresh token
        String newRefreshToken = jwtService.generateRefreshToken();
        session.setPreviousRefreshTokenHash(session.getRefreshTokenHash());
        session.setRefreshTokenHash(jwtService.hashToken(newRefreshToken));
        session.setLastActiveAt(now);
        sessionRepo.save(session);

        String accessToken = jwtService.createAccessToken(user, session.getId(), session.getClientType());
        return new AuthTokenResponse(accessToken, newRefreshToken, props.getAccessTokenMinutes() * 60, toProfile(user));
    }

    @Transactional(readOnly = true)
    public UserProfileDto getMe(AuthPrincipal principal) {
        User user = userRepo.findById(principal.userId())
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_NOT_FOUND", "账号不存在"));
        return toProfile(user);
    }

    @Transactional
    public void changePassword(AuthPrincipal principal, ChangePasswordRequest req) {
        User user = userRepo.findById(principal.userId())
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_NOT_FOUND", "账号不存在"));

        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_WRONG", "当前密码不正确");
        }
        if (passwordEncoder.matches(req.newPassword(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_SAME", "新密码不能与当前密码相同");
        }
        validatePasswordStrength(req.newPassword());

        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        user.setMustChangePassword(false);
        user.setTempPasswordExpiresAt(null);
        userRepo.save(user);

        // Revoke all active sessions so user re-authenticates cleanly
        sessionRepo.revokeAllByUserId(user.getId(), Instant.now());
        auditService.recordInTx("OPERATION", principal, "PASSWORD_CHANGED", "USER", String.valueOf(user.getId()), "SUCCESS", "用户自行修改密码，已撤销全部旧会话");
    }

    @Transactional
    public UserProfileDto updateProfile(AuthPrincipal principal, UpdateProfileRequest req) {
        User user = userRepo.findById(principal.userId())
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_NOT_FOUND", "账号不存在"));
        user.setDisplayName(req.displayName().trim());
        user.setEmail(req.email() == null ? null : req.email().trim());
        user.setDepartment(req.department() == null ? null : req.department().trim());
        userRepo.save(user);
        auditService.recordInTx("OPERATION", principal, "PROFILE_UPDATED", "USER", String.valueOf(user.getId()), "SUCCESS", "更新个人资料");
        return toProfile(user);
    }

    @Transactional
    public void logout(AuthPrincipal principal) {
        sessionRepo.findById(principal.sessionId()).ifPresent(s -> {
            s.setRevoked(true);
            s.setRevokedAt(Instant.now());
            sessionRepo.save(s);
        });
        auditService.recordInTx("LOGIN", principal, "LOGOUT", "SESSION", principal.sessionId(), "SUCCESS", "主动注销当前会话");
    }

    @Transactional(readOnly = true)
    public List<SessionItemDto> listMySessions(AuthPrincipal principal) {
        return sessionRepo.findByUserIdAndRevokedFalseAndExpiresAtAfterOrderByLastActiveAtDesc(principal.userId(), Instant.now())
            .stream()
            .map(s -> new SessionItemDto(
                s.getId(),
                s.getClientType(),
                s.getIpAddress(),
                s.getUserAgent(),
                s.getCreatedAt(),
                s.getLastActiveAt(),
                s.getExpiresAt(),
                s.getId().equals(principal.sessionId())
            ))
            .toList();
    }

    @Transactional
    public void revokeMySession(AuthPrincipal principal, String sessionId) {
        UserSession target = sessionRepo.findByIdAndUserId(sessionId, principal.userId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "会话不存在"));
        if (!target.isRevoked()) {
            target.setRevoked(true);
            target.setRevokedAt(Instant.now());
            sessionRepo.save(target);
            auditService.recordInTx("LOGIN", principal, "SESSION_REVOKED", "SESSION", target.getId(),
                "SUCCESS", "用户主动下线终端会话 (" + target.getClientType() + ")");
        }
    }

    @Transactional
    public int revokeOtherSessions(AuthPrincipal principal) {
        int count = sessionRepo.revokeOthersByUserId(principal.userId(), principal.sessionId(), Instant.now());
        if (count > 0) {
            auditService.recordInTx("LOGIN", principal, "OTHER_SESSIONS_REVOKED", "SESSION", principal.sessionId(),
                "SUCCESS", "用户一键下线其他 " + count + " 个在线终端会话");
        }
        return count;
    }

    private void validatePasswordStrength(String pwd) {
        boolean hasLetter = pwd.chars().anyMatch(Character::isLetter);
        boolean hasDigit = pwd.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", "密码需至少包含字母和数字");
        }
    }

    private String normalizeClientType(String raw) {
        if (raw == null) return "WEB";
        String up = raw.trim().toUpperCase();
        return "DESKTOP".equals(up) ? "DESKTOP" : "WEB";
    }

    public static UserProfileDto toProfile(User user) {
        List<String> perms = user.getRole().getPermissions().stream()
            .map(Permission::getCode)
            .sorted()
            .toList();
        return new UserProfileDto(
            user.getId(),
            user.getUsername(),
            user.getDisplayName(),
            user.getEmail(),
            user.getDepartment(),
            user.getRole().getCode(),
            user.getRole().getName(),
            user.getRole().getDataScope(),
            user.getRole().getHomeRoute(),
            user.getStatus(),
            user.isMustChangePassword(),
            user.getLastLoginAt(),
            user.getCreatedAt(),
            perms
        );
    }
}

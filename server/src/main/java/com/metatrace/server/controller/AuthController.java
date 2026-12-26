package com.metatrace.server.controller;

import com.metatrace.server.config.ApiException;
import com.metatrace.server.dto.AuthDtos.*;
import com.metatrace.server.security.AuthGuard;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.security.SecurityProperties;
import com.metatrace.server.service.AuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private static final String REFRESH_COOKIE = "mt_refresh";

    private final AuthService authService;
    private final AuthGuard guard;
    private final SecurityProperties props;

    public AuthController(AuthService authService, AuthGuard guard, SecurityProperties props) {
        this.authService = authService;
        this.guard = guard;
        this.props = props;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "service", "MetaTrace Server",
            "version", "1.0.0",
            "timestamp", Instant.now().toString()
        );
    }

    @PostMapping("/auth/login")
    public ResponseEntity<AuthTokenResponse> login(
        @Valid @RequestBody LoginRequest req,
        HttpServletRequest httpReq,
        HttpServletResponse httpRes
    ) {
        AuthTokenResponse resp = authService.login(req, httpReq);
        boolean isDesktop = "DESKTOP".equalsIgnoreCase(req.clientType());
        if (!isDesktop) {
            setRefreshCookie(httpRes, resp.refreshToken(), Duration.ofDays(props.getRefreshTokenDays()));
            // Web client receives refresh token via HttpOnly cookie only
            return ResponseEntity.ok(new AuthTokenResponse(resp.accessToken(), null, resp.expiresInSeconds(), resp.user()));
        }
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/auth/refresh")
    public ResponseEntity<AuthTokenResponse> refresh(
        @RequestBody(required = false) RefreshRequest req,
        HttpServletRequest httpReq,
        HttpServletResponse httpRes
    ) {
        String bodyToken = req != null ? req.refreshToken() : null;
        String cookieToken = extractCookie(httpReq, REFRESH_COOKIE);
        boolean usingCookie = (bodyToken == null || bodyToken.isBlank()) && cookieToken != null;

        if (usingCookie) {
            validateCsrfOrigin(httpReq);
        }

        String rawToken = usingCookie ? cookieToken : bodyToken;
        AuthTokenResponse resp = authService.refresh(rawToken);

        if (usingCookie) {
            setRefreshCookie(httpRes, resp.refreshToken(), Duration.ofDays(props.getRefreshTokenDays()));
            return ResponseEntity.ok(new AuthTokenResponse(resp.accessToken(), null, resp.expiresInSeconds(), resp.user()));
        }
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/auth/me")
    public UserProfileDto me() {
        return authService.getMe(guard.current());
    }

    @PutMapping("/auth/profile")
    public UserProfileDto updateProfile(@Valid @RequestBody UpdateProfileRequest req) {
        return authService.updateProfile(guard.current(), req);
    }

    @PostMapping("/auth/password")
    public Map<String, Object> changePassword(
        @Valid @RequestBody ChangePasswordRequest req,
        HttpServletResponse httpRes
    ) {
        authService.changePassword(guard.current(), req);
        clearRefreshCookie(httpRes);
        return Map.of("message", "密码已修改，全部旧会话已撤销，请使用新密码重新登录");
    }

    @PostMapping("/auth/logout")
    public Map<String, Object> logout(HttpServletResponse httpRes) {
        AuthPrincipal principal = guard.current();
        authService.logout(principal);
        clearRefreshCookie(httpRes);
        return Map.of("message", "已安全退出登录");
    }

    @GetMapping("/auth/sessions")
    public java.util.List<SessionItemDto> mySessions() {
        return authService.listMySessions(guard.current());
    }

    @DeleteMapping("/auth/sessions/others")
    public Map<String, Object> revokeOtherSessions() {
        int count = authService.revokeOtherSessions(guard.current());
        return Map.of("revokedCount", count, "message", count > 0 ? "已下线其他 " + count + " 个终端会话" : "当前无其他在线设备");
    }

    @DeleteMapping("/auth/sessions/{id}")
    public Map<String, Object> revokeSession(@PathVariable String id, HttpServletResponse httpRes) {
        AuthPrincipal principal = guard.current();
        authService.revokeMySession(principal, id);
        if (principal.sessionId().equals(id)) {
            clearRefreshCookie(httpRes);
        }
        return Map.of("message", "已下线该会话");
    }

    private void setRefreshCookie(HttpServletResponse res, String token, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, token)
            .httpOnly(true)
            .secure(props.isCookieSecure())
            .sameSite("Lax")
            .path("/api/v1/auth")
            .maxAge(maxAge)
            .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse res) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
            .httpOnly(true)
            .secure(props.isCookieSecure())
            .sameSite("Lax")
            .path("/api/v1/auth")
            .maxAge(Duration.ZERO)
            .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String extractCookie(HttpServletRequest req, String name) {
        if (req.getCookies() == null) return null;
        return Arrays.stream(req.getCookies())
            .filter(c -> name.equals(c.getName()))
            .map(Cookie::getValue)
            .findFirst()
            .orElse(null);
    }

    private void validateCsrfOrigin(HttpServletRequest req) {
        String origin = req.getHeader("Origin");
        String clientHeader = req.getHeader("X-MetaTrace-Client");
        if (origin != null && !origin.isBlank() && !origin.equals("null")) {
            boolean allowed = origin.startsWith("http://localhost")
                || origin.startsWith("http://127.0.0.1")
                || props.getAllowedOrigins().contains(origin);
            if (!allowed) {
                throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_ORIGIN_BLOCKED", "非法来源请求");
            }
        }
        if (clientHeader == null || clientHeader.isBlank()) {
            // Allow standard same-site requests with Origin, require header if Origin absent
            if (origin == null || origin.isBlank()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_HEADER_REQUIRED", "缺少客户端防伪校验头");
            }
        }
    }
}

package com.metatrace.server.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.metatrace.server.entity.Permission;
import com.metatrace.server.entity.User;
import com.metatrace.server.entity.UserSession;
import com.metatrace.server.repository.UserRepository;
import com.metatrace.server.repository.UserSessionRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {
    private static final Set<String> PASSWORD_CHANGE_ALLOWED = Set.of(
        "/api/v1/auth/me",
        "/api/v1/auth/password",
        "/api/v1/auth/logout",
        "/api/v1/auth/refresh"
    );

    private final JwtService jwtService;
    private final UserSessionRepository sessionRepo;
    private final UserRepository userRepo;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(
        JwtService jwtService,
        UserSessionRepository sessionRepo,
        UserRepository userRepo,
        ObjectMapper objectMapper
    ) {
        this.jwtService = jwtService;
        this.sessionRepo = sessionRepo;
        this.userRepo = userRepo;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String reqId = request.getHeader("X-Request-Id");
        if (reqId == null || reqId.isBlank()) {
            reqId = UUID.randomUUID().toString();
        }
        request.setAttribute("requestId", reqId);
        response.setHeader("X-Request-Id", reqId);

        String path = request.getRequestURI();
        if (path.startsWith("/api/v1/auth/login") || path.startsWith("/api/v1/auth/refresh") || path.startsWith("/api/v1/health")) {
            filterChain.doFilter(request, response);
            return;
        }

        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7).trim();
            try {
                Claims claims = jwtService.parseAndValidate(token);
                Long userId = Long.parseLong(claims.getSubject());
                String sessionId = claims.get("sid", String.class);

                Optional<UserSession> sessionOpt = sessionRepo.findById(sessionId);
                if (sessionOpt.isEmpty() || sessionOpt.get().isRevoked()
                    || !sessionOpt.get().getUserId().equals(userId)
                    || sessionOpt.get().getExpiresAt().isBefore(Instant.now())) {
                    writeError(response, 401, "SESSION_INVALID", "会话已失效，请重新登录", reqId);
                    return;
                }

                Optional<User> userOpt = userRepo.findById(userId);
                if (userOpt.isEmpty() || !userOpt.get().isActive() || userOpt.get().isLockedNow()) {
                    writeError(response, 401, "ACCOUNT_UNAVAILABLE", "账号已停用或被锁定，请重新登录", reqId);
                    return;
                }

                User user = userOpt.get();
                // Check if role changed since token was issued (extra defense in depth)
                String tokenRole = claims.get("role", String.class);
                if (!user.getRole().getCode().equals(tokenRole)) {
                    writeError(response, 401, "ROLE_CHANGED", "账号角色已变更，请重新登录", reqId);
                    return;
                }

                if (user.isMustChangePassword() && !PASSWORD_CHANGE_ALLOWED.contains(path)) {
                    writeError(response, 403, "MUST_CHANGE_PASSWORD", "首次登录或密码重置后必须先修改密码", reqId);
                    return;
                }

                Set<String> perms = user.getRole().getPermissions().stream()
                    .map(Permission::getCode)
                    .collect(Collectors.toUnmodifiableSet());

                AuthPrincipal principal = new AuthPrincipal(
                    user.getId(),
                    user.getUsername(),
                    user.getDisplayName(),
                    user.getRole().getCode(),
                    user.getRole().getName(),
                    user.getRole().getDataScope(),
                    sessionId,
                    user.isMustChangePassword(),
                    perms
                );

                List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                authorities.add(new SimpleGrantedAuthority("ROLE_" + user.getRole().getCode()));
                perms.forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));

                var auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (Exception ex) {
                writeError(response, 401, "TOKEN_INVALID", "访问令牌无效或已过期", reqId);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, int status, String code, String message, String reqId) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status);
        body.put("code", code);
        body.put("message", message);
        body.put("requestId", reqId);
        objectMapper.writeValue(response.getWriter(), body);
    }
}

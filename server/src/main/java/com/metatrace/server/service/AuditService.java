package com.metatrace.server.service;

import com.metatrace.server.entity.AuditEvent;
import com.metatrace.server.repository.AuditEventRepository;
import com.metatrace.server.security.AuthPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuditService {
    private final AuditEventRepository repo;

    public AuditService(AuditEventRepository repo) {
        this.repo = repo;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditEvent recordNewTx(
        String category,
        Long actorUserId,
        String actorUsername,
        String actorRole,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String reason
    ) {
        return saveEvent(category, actorUserId, actorUsername, actorRole, action, targetType, targetId, outcome, reason);
    }

    @Transactional
    public AuditEvent recordInTx(
        String category,
        AuthPrincipal actor,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String reason
    ) {
        return saveEvent(
            category,
            actor == null ? null : actor.userId(),
            actor == null ? "anonymous" : actor.username(),
            actor == null ? "ANONYMOUS" : actor.roleCode(),
            action,
            targetType,
            targetId,
            outcome,
            reason
        );
    }

    public void recordDenied(AuthPrincipal actor, String action, String targetType, String targetId, String reason) {
        recordNewTx(
            "OPERATION",
            actor == null ? null : actor.userId(),
            actor == null ? "anonymous" : actor.username(),
            actor == null ? "ANONYMOUS" : actor.roleCode(),
            action,
            targetType,
            targetId,
            "DENIED",
            reason
        );
    }

    private AuditEvent saveEvent(
        String category,
        Long actorUserId,
        String actorUsername,
        String actorRole,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String reason
    ) {
        AuditEvent ev = new AuditEvent();
        ev.setEventCategory(category);
        ev.setActorUserId(actorUserId);
        ev.setActorUsername(actorUsername == null ? "anonymous" : actorUsername);
        ev.setActorRole(actorRole == null ? "ANONYMOUS" : actorRole);
        ev.setAction(action);
        ev.setTargetType(targetType);
        ev.setTargetId(targetId);
        ev.setOutcome(outcome);
        ev.setReason(reason != null && reason.length() > 490 ? reason.substring(0, 490) : reason);
        ev.setCreatedAt(Instant.now());

        HttpServletRequest req = currentRequest();
        if (req != null) {
            Object reqId = req.getAttribute("requestId");
            ev.setRequestId(reqId != null ? reqId.toString() : UUID.randomUUID().toString());
            ev.setIpAddress(extractIp(req));
        } else {
            ev.setRequestId(UUID.randomUUID().toString());
            ev.setIpAddress("system");
        }
        return repo.save(ev);
    }

    public static HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) {
            return sra.getRequest();
        }
        return null;
    }

    public static String extractIp(HttpServletRequest req) {
        String forwarded = req.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

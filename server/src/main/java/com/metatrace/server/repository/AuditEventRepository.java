package com.metatrace.server.repository;

import com.metatrace.server.entity.AuditEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {
    long countByAction(String action);
    long countByActionIn(List<String> actions);
    @Query("""
        SELECT e FROM AuditEvent e
        WHERE (:category IS NULL OR e.eventCategory = :category)
          AND (:actor IS NULL OR LOWER(e.actorUsername) LIKE LOWER(CONCAT('%', :actor, '%')))
          AND (:action IS NULL OR e.action = :action)
          AND (:outcome IS NULL OR e.outcome = :outcome)
          AND (:taskId IS NULL OR (e.action = 'TASK_SUBMITTED' AND e.targetType = 'TASK' AND e.targetId = :taskId))
          AND (:from IS NULL OR e.createdAt >= :from)
          AND (:to IS NULL OR e.createdAt <= :to)
        ORDER BY e.createdAt DESC, e.id DESC
        """)
    Page<AuditEvent> search(
        @Param("category") String category,
        @Param("actor") String actor,
        @Param("action") String action,
        @Param("outcome") String outcome,
        @Param("taskId") String taskId,
        @Param("from") Instant from,
        @Param("to") Instant to,
        Pageable pageable
    );

    @Query("""
        SELECT e FROM AuditEvent e
        WHERE (:category IS NULL OR e.eventCategory = :category)
          AND (:actor IS NULL OR LOWER(e.actorUsername) LIKE LOWER(CONCAT('%', :actor, '%')))
          AND (:action IS NULL OR e.action = :action)
          AND (:outcome IS NULL OR e.outcome = :outcome)
          AND (:from IS NULL OR e.createdAt >= :from)
          AND (:to IS NULL OR e.createdAt <= :to)
        ORDER BY e.createdAt DESC, e.id DESC
        """)
    List<AuditEvent> findForExport(
        @Param("category") String category,
        @Param("actor") String actor,
        @Param("action") String action,
        @Param("outcome") String outcome,
        @Param("from") Instant from,
        @Param("to") Instant to
    );
}

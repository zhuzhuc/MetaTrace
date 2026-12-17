package com.metatrace.server.repository;

import com.metatrace.server.entity.TaskRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TaskRecordRepository extends JpaRepository<TaskRecord, Long> {
    Optional<TaskRecord> findByUserIdAndTaskUuid(Long userId, String taskUuid);

    @Query("""
        SELECT t FROM TaskRecord t
        WHERE (:userId IS NULL OR t.userId = :userId)
          AND (:username IS NULL OR LOWER(t.username) LIKE LOWER(CONCAT('%', :username, '%'))
               OR LOWER(t.userDisplayName) LIKE LOWER(CONCAT('%', :username, '%')))
          AND (:q IS NULL OR LOWER(t.taskUuid) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(t.username) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(t.userDisplayName) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(t.primaryFormat) LIKE LOWER(CONCAT('%', :q, '%')))
          AND (:format IS NULL OR t.primaryFormat = :format)
          AND (:metric IS NULL
               OR (:metric = 'SCANNED' AND t.scannedFiles > 0)
               OR (:metric = 'HIGH_BEFORE' AND t.highRiskBefore > 0)
               OR (:metric = 'HIGH_AFTER' AND t.highRiskAfter > 0)
               OR (:metric = 'HIT' AND t.hitFiles > 0))
          AND (:risk IS NULL OR t.primaryRiskBefore = :risk)
          AND (:status IS NULL OR t.primaryStatus = :status)
          AND (:ruleVersion IS NULL OR t.ruleVersionNumber = :ruleVersion)
          AND (:from IS NULL OR t.completedAt >= :from)
          AND (:to IS NULL OR t.completedAt <= :to)
        ORDER BY t.completedAt DESC, t.id DESC
        """)
    Page<TaskRecord> search(
        @Param("userId") Long userId,
        @Param("username") String username,
        @Param("q") String q,
        @Param("format") String format,
        @Param("metric") String metric,
        @Param("risk") String risk,
        @Param("status") String status,
        @Param("ruleVersion") Integer ruleVersion,
        @Param("from") Instant from,
        @Param("to") Instant to,
        Pageable pageable
    );

    @Query("""
        SELECT t FROM TaskRecord t
        WHERE (:userId IS NULL OR t.userId = :userId)
          AND (:from IS NULL OR t.completedAt >= :from)
          AND (:to IS NULL OR t.completedAt <= :to)
        ORDER BY t.completedAt ASC
        """)
    List<TaskRecord> findForStats(@Param("userId") Long userId, @Param("from") Instant from, @Param("to") Instant to);
}

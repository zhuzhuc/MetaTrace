package com.metatrace.server.repository;

import com.metatrace.server.entity.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, String> {
    Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash);
    Optional<UserSession> findByPreviousRefreshTokenHash(String previousRefreshTokenHash);
    List<UserSession> findByUserIdAndRevokedFalse(Long userId);
    List<UserSession> findByUserIdAndRevokedFalseAndExpiresAtAfterOrderByLastActiveAtDesc(Long userId, Instant now);
    Optional<UserSession> findByIdAndUserId(String id, Long userId);

    @Modifying
    @Query("UPDATE UserSession s SET s.revoked = true, s.revokedAt = :now WHERE s.userId = :userId AND s.revoked = false")
    int revokeAllByUserId(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE UserSession s SET s.revoked = true, s.revokedAt = :now WHERE s.userId = :userId AND s.id <> :keepSessionId AND s.revoked = false")
    int revokeOthersByUserId(@Param("userId") Long userId, @Param("keepSessionId") String keepSessionId, @Param("now") Instant now);
}

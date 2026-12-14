package com.metatrace.server.repository;

import com.metatrace.server.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsernameIgnoreCase(String username);
    boolean existsByUsernameIgnoreCase(String username);

    @Query("SELECT COUNT(u) FROM User u WHERE u.role.code = :roleCode AND u.status = 'ACTIVE'")
    long countActiveByRoleCode(@Param("roleCode") String roleCode);

    @Query("""
        SELECT u FROM User u
        WHERE (:q IS NULL OR LOWER(u.username) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(u.displayName) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(u.department, '')) LIKE LOWER(CONCAT('%', :q, '%')))
          AND (:roleCode IS NULL OR u.role.code = :roleCode)
          AND (:status IS NULL OR u.status = :status)
        ORDER BY u.id ASC
        """)
    Page<User> search(@Param("q") String q, @Param("roleCode") String roleCode, @Param("status") String status, Pageable pageable);
}

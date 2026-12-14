package com.metatrace.server.repository;

import com.metatrace.server.entity.RuleVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface RuleVersionRepository extends JpaRepository<RuleVersion, Long> {
    Optional<RuleVersion> findByActiveTrue();
    Optional<RuleVersion> findByVersionNumber(int versionNumber);
    List<RuleVersion> findAllByOrderByVersionNumberDesc();
    Optional<RuleVersion> findTopByOrderByVersionNumberDesc();
}

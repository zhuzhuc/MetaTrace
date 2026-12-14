package com.metatrace.server.repository;

import com.metatrace.server.entity.RuleDraft;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface RuleDraftRepository extends JpaRepository<RuleDraft, Long> {
    List<RuleDraft> findAllByOrderByUpdatedAtDesc();
}

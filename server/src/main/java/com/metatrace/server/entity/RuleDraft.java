package com.metatrace.server.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "rule_drafts")
public class RuleDraft {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "base_version_number", nullable = false)
    private int baseVersionNumber;

    @Column(name = "updated_by_user_id")
    private Long updatedByUserId;

    @Column(name = "updated_by_username", nullable = false, length = 64)
    private String updatedByUsername;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "items_json", nullable = false, columnDefinition = "TEXT")
    private String itemsJson;

    public Long getId() { return id; }
    public int getBaseVersionNumber() { return baseVersionNumber; }
    public void setBaseVersionNumber(int baseVersionNumber) { this.baseVersionNumber = baseVersionNumber; }
    public Long getUpdatedByUserId() { return updatedByUserId; }
    public void setUpdatedByUserId(Long updatedByUserId) { this.updatedByUserId = updatedByUserId; }
    public String getUpdatedByUsername() { return updatedByUsername; }
    public void setUpdatedByUsername(String updatedByUsername) { this.updatedByUsername = updatedByUsername; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public String getItemsJson() { return itemsJson; }
    public void setItemsJson(String itemsJson) { this.itemsJson = itemsJson; }
}

package com.metatrace.server.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "rule_versions")
public class RuleVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "version_number", nullable = false, unique = true)
    private int versionNumber;

    @Column(nullable = false)
    private boolean active = false;

    @Column(name = "published_by_user_id")
    private Long publishedByUserId;

    @Column(name = "published_by_username", nullable = false, length = 64)
    private String publishedByUsername;

    @Column(name = "publish_reason", nullable = false, length = 500)
    private String publishReason;

    @Column(name = "source_version_number")
    private Integer sourceVersionNumber;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt = Instant.now();

    @OneToMany(mappedBy = "ruleVersion", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("sortOrder ASC, id ASC")
    private List<RuleItem> items = new ArrayList<>();

    public Long getId() { return id; }
    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Long getPublishedByUserId() { return publishedByUserId; }
    public void setPublishedByUserId(Long publishedByUserId) { this.publishedByUserId = publishedByUserId; }
    public String getPublishedByUsername() { return publishedByUsername; }
    public void setPublishedByUsername(String publishedByUsername) { this.publishedByUsername = publishedByUsername; }
    public String getPublishReason() { return publishReason; }
    public void setPublishReason(String publishReason) { this.publishReason = publishReason; }
    public Integer getSourceVersionNumber() { return sourceVersionNumber; }
    public void setSourceVersionNumber(Integer sourceVersionNumber) { this.sourceVersionNumber = sourceVersionNumber; }
    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant publishedAt) { this.publishedAt = publishedAt; }
    public List<RuleItem> getItems() { return items; }
    public void setItems(List<RuleItem> items) { this.items = items; }
}

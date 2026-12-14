package com.metatrace.server.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
    name = "tasks",
    uniqueConstraints = @UniqueConstraint(name = "uk_tasks_user_uuid", columnNames = {"user_id", "task_uuid"}),
    indexes = @Index(name = "idx_tasks_completed", columnList = "completed_at")
)
public class TaskRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_uuid", nullable = false, length = 64)
    private String taskUuid;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 64)
    private String username;

    @Column(name = "user_display_name", nullable = false, length = 64)
    private String userDisplayName;

    @Column(name = "rule_version_number", nullable = false)
    private int ruleVersionNumber;

    @Column(name = "client_type", nullable = false, length = 16)
    private String clientType = "DESKTOP";

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "completed_at", nullable = false)
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "payload_hash", nullable = false, length = 128)
    private String payloadHash;

    @Column(name = "total_files", nullable = false)
    private int totalFiles;

    @Column(name = "scanned_files", nullable = false)
    private int scannedFiles;

    @Column(name = "hit_files", nullable = false)
    private int hitFiles;

    @Column(name = "cleaned_files", nullable = false)
    private int cleanedFiles;

    @Column(name = "partial_files", nullable = false)
    private int partialFiles;

    @Column(name = "untouched_files", nullable = false)
    private int untouchedFiles;

    @Column(name = "no_hit_files", nullable = false)
    private int noHitFiles;

    @Column(name = "failed_files", nullable = false)
    private int failedFiles;

    @Column(name = "skipped_files", nullable = false)
    private int skippedFiles;

    @Column(name = "high_risk_before", nullable = false)
    private int highRiskBefore;

    @Column(name = "medium_risk_before", nullable = false)
    private int mediumRiskBefore;

    @Column(name = "low_risk_before", nullable = false)
    private int lowRiskBefore;

    @Column(name = "high_risk_after", nullable = false)
    private int highRiskAfter;

    @Column(name = "medium_risk_after", nullable = false)
    private int mediumRiskAfter;

    @Column(name = "low_risk_after", nullable = false)
    private int lowRiskAfter;

    @Column(name = "primary_format", nullable = false, length = 32)
    private String primaryFormat = "MIXED";

    @Column(name = "primary_risk_before", nullable = false, length = 16)
    private String primaryRiskBefore = "NONE";

    @Column(name = "primary_status", nullable = false, length = 24)
    private String primaryStatus = "NO_HIT";

    @OneToMany(mappedBy = "task", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<TaskSummaryItem> summaryItems = new ArrayList<>();

    @OneToMany(mappedBy = "task", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<TaskFieldStat> fieldStats = new ArrayList<>();

    public Long getId() { return id; }
    public String getTaskUuid() { return taskUuid; }
    public void setTaskUuid(String taskUuid) { this.taskUuid = taskUuid; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getUserDisplayName() { return userDisplayName; }
    public void setUserDisplayName(String userDisplayName) { this.userDisplayName = userDisplayName; }
    public int getRuleVersionNumber() { return ruleVersionNumber; }
    public void setRuleVersionNumber(int ruleVersionNumber) { this.ruleVersionNumber = ruleVersionNumber; }
    public String getClientType() { return clientType; }
    public void setClientType(String clientType) { this.clientType = clientType; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public String getPayloadHash() { return payloadHash; }
    public void setPayloadHash(String payloadHash) { this.payloadHash = payloadHash; }
    public int getTotalFiles() { return totalFiles; }
    public void setTotalFiles(int totalFiles) { this.totalFiles = totalFiles; }
    public int getScannedFiles() { return scannedFiles; }
    public void setScannedFiles(int scannedFiles) { this.scannedFiles = scannedFiles; }
    public int getHitFiles() { return hitFiles; }
    public void setHitFiles(int hitFiles) { this.hitFiles = hitFiles; }
    public int getCleanedFiles() { return cleanedFiles; }
    public void setCleanedFiles(int cleanedFiles) { this.cleanedFiles = cleanedFiles; }
    public int getPartialFiles() { return partialFiles; }
    public void setPartialFiles(int partialFiles) { this.partialFiles = partialFiles; }
    public int getUntouchedFiles() { return untouchedFiles; }
    public void setUntouchedFiles(int untouchedFiles) { this.untouchedFiles = untouchedFiles; }
    public int getNoHitFiles() { return noHitFiles; }
    public void setNoHitFiles(int noHitFiles) { this.noHitFiles = noHitFiles; }
    public int getFailedFiles() { return failedFiles; }
    public void setFailedFiles(int failedFiles) { this.failedFiles = failedFiles; }
    public int getSkippedFiles() { return skippedFiles; }
    public void setSkippedFiles(int skippedFiles) { this.skippedFiles = skippedFiles; }
    public int getHighRiskBefore() { return highRiskBefore; }
    public void setHighRiskBefore(int highRiskBefore) { this.highRiskBefore = highRiskBefore; }
    public int getMediumRiskBefore() { return mediumRiskBefore; }
    public void setMediumRiskBefore(int mediumRiskBefore) { this.mediumRiskBefore = mediumRiskBefore; }
    public int getLowRiskBefore() { return lowRiskBefore; }
    public void setLowRiskBefore(int lowRiskBefore) { this.lowRiskBefore = lowRiskBefore; }
    public int getHighRiskAfter() { return highRiskAfter; }
    public void setHighRiskAfter(int highRiskAfter) { this.highRiskAfter = highRiskAfter; }
    public int getMediumRiskAfter() { return mediumRiskAfter; }
    public void setMediumRiskAfter(int mediumRiskAfter) { this.mediumRiskAfter = mediumRiskAfter; }
    public int getLowRiskAfter() { return lowRiskAfter; }
    public void setLowRiskAfter(int lowRiskAfter) { this.lowRiskAfter = lowRiskAfter; }
    public String getPrimaryFormat() { return primaryFormat; }
    public void setPrimaryFormat(String primaryFormat) { this.primaryFormat = primaryFormat; }
    public String getPrimaryRiskBefore() { return primaryRiskBefore; }
    public void setPrimaryRiskBefore(String primaryRiskBefore) { this.primaryRiskBefore = primaryRiskBefore; }
    public String getPrimaryStatus() { return primaryStatus; }
    public void setPrimaryStatus(String primaryStatus) { this.primaryStatus = primaryStatus; }
    public List<TaskSummaryItem> getSummaryItems() { return summaryItems; }
    public void setSummaryItems(List<TaskSummaryItem> summaryItems) { this.summaryItems = summaryItems; }
    public List<TaskFieldStat> getFieldStats() { return fieldStats; }
    public void setFieldStats(List<TaskFieldStat> fieldStats) { this.fieldStats = fieldStats; }
}

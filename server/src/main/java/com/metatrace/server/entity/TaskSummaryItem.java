package com.metatrace.server.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "task_summary")
public class TaskSummaryItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false)
    private TaskRecord task;

    @Column(name = "file_format", nullable = false, length = 16)
    private String fileFormat;

    @Column(name = "detect_status", nullable = false, length = 24)
    private String detectStatus;

    @Column(name = "clean_outcome", nullable = false, length = 24)
    private String cleanOutcome;

    @Column(name = "risk_before", nullable = false, length = 16)
    private String riskBefore;

    @Column(name = "risk_after", nullable = false, length = 16)
    private String riskAfter;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "file_count", nullable = false)
    private int fileCount;

    public Long getId() { return id; }
    public TaskRecord getTask() { return task; }
    public void setTask(TaskRecord task) { this.task = task; }
    public String getFileFormat() { return fileFormat; }
    public void setFileFormat(String fileFormat) { this.fileFormat = fileFormat; }
    public String getDetectStatus() { return detectStatus; }
    public void setDetectStatus(String detectStatus) { this.detectStatus = detectStatus; }
    public String getCleanOutcome() { return cleanOutcome; }
    public void setCleanOutcome(String cleanOutcome) { this.cleanOutcome = cleanOutcome; }
    public String getRiskBefore() { return riskBefore; }
    public void setRiskBefore(String riskBefore) { this.riskBefore = riskBefore; }
    public String getRiskAfter() { return riskAfter; }
    public void setRiskAfter(String riskAfter) { this.riskAfter = riskAfter; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public int getFileCount() { return fileCount; }
    public void setFileCount(int fileCount) { this.fileCount = fileCount; }
}

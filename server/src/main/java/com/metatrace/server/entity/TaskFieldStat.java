package com.metatrace.server.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "task_fields")
public class TaskFieldStat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false)
    private TaskRecord task;

    @Column(name = "field_key", nullable = false, length = 64)
    private String fieldKey;

    @Column(name = "field_label", nullable = false, length = 64)
    private String fieldLabel;

    @Column(name = "hit_count", nullable = false)
    private int hitCount;

    @Column(name = "cleaned_count", nullable = false)
    private int cleanedCount;

    @Column(name = "residual_count", nullable = false)
    private int residualCount;

    public Long getId() { return id; }
    public TaskRecord getTask() { return task; }
    public void setTask(TaskRecord task) { this.task = task; }
    public String getFieldKey() { return fieldKey; }
    public void setFieldKey(String fieldKey) { this.fieldKey = fieldKey; }
    public String getFieldLabel() { return fieldLabel; }
    public void setFieldLabel(String fieldLabel) { this.fieldLabel = fieldLabel; }
    public int getHitCount() { return hitCount; }
    public void setHitCount(int hitCount) { this.hitCount = hitCount; }
    public int getCleanedCount() { return cleanedCount; }
    public void setCleanedCount(int cleanedCount) { this.cleanedCount = cleanedCount; }
    public int getResidualCount() { return residualCount; }
    public void setResidualCount(int residualCount) { this.residualCount = residualCount; }
}

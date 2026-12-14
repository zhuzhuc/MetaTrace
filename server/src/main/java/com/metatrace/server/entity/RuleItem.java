package com.metatrace.server.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "rule_items")
public class RuleItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rule_version_id", nullable = false)
    private RuleVersion ruleVersion;

    @Column(name = "field_key", nullable = false, length = 64)
    private String fieldKey;

    @Column(name = "field_label", nullable = false, length = 64)
    private String fieldLabel;

    @Column(nullable = false, length = 128)
    private String formats;

    @Column(name = "risk_level", nullable = false, length = 16)
    private String riskLevel;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "default_clean", nullable = false)
    private boolean defaultClean = true;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;

    public Long getId() { return id; }
    public RuleVersion getRuleVersion() { return ruleVersion; }
    public void setRuleVersion(RuleVersion ruleVersion) { this.ruleVersion = ruleVersion; }
    public String getFieldKey() { return fieldKey; }
    public void setFieldKey(String fieldKey) { this.fieldKey = fieldKey; }
    public String getFieldLabel() { return fieldLabel; }
    public void setFieldLabel(String fieldLabel) { this.fieldLabel = fieldLabel; }
    public String getFormats() { return formats; }
    public void setFormats(String formats) { this.formats = formats; }
    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isDefaultClean() { return defaultClean; }
    public void setDefaultClean(boolean defaultClean) { this.defaultClean = defaultClean; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
}

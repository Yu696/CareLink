package com.carelink.li.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 药品相互作用知识，支撑 LI-DRUG-04。知识不足时接口返回 unchecked=true。
 */
@TableName("drug_interaction")
public class DrugInteraction {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long drugIdA;
    private Long drugIdB;
    private String severity;
    private String description;
    private Boolean enabled;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getDrugIdA() {
        return drugIdA;
    }

    public void setDrugIdA(Long drugIdA) {
        this.drugIdA = drugIdA;
    }

    public Long getDrugIdB() {
        return drugIdB;
    }

    public void setDrugIdB(Long drugIdB) {
        this.drugIdB = drugIdB;
    }

    public String getSeverity() {
        return severity;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}

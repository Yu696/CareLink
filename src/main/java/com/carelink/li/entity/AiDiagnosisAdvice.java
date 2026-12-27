package com.carelink.li.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 检查全部完成后的 AI 诊断建议，只供门诊医生参考。
 */
@TableName("ai_diagnosis_advice")
public class AiDiagnosisAdvice {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long examOrderId;
    private Long registrationId;
    private Long patientId;
    private String diagnosisAdvice;
    private String evidence;
    private String allergyStatus;
    private String status;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getExamOrderId() {
        return examOrderId;
    }

    public void setExamOrderId(Long examOrderId) {
        this.examOrderId = examOrderId;
    }

    public Long getRegistrationId() {
        return registrationId;
    }

    public void setRegistrationId(Long registrationId) {
        this.registrationId = registrationId;
    }

    public Long getPatientId() {
        return patientId;
    }

    public void setPatientId(Long patientId) {
        this.patientId = patientId;
    }

    public String getDiagnosisAdvice() {
        return diagnosisAdvice;
    }

    public void setDiagnosisAdvice(String diagnosisAdvice) {
        this.diagnosisAdvice = diagnosisAdvice;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public String getAllergyStatus() {
        return allergyStatus;
    }

    public void setAllergyStatus(String allergyStatus) {
        this.allergyStatus = allergyStatus;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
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

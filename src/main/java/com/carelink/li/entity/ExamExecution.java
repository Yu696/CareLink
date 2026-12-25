package com.carelink.li.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 已缴费检查申请的执行、分诊与结果。examRequestId 由沈组生成。
 */
@TableName("exam_execution")
public class ExamExecution {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long examOrderId;
    private String examOrderNo;
    private Long examRequestId;
    private Long registrationId;
    private Long patientId;
    private Long orderingDoctorId;
    private Long medicalTechnologyId;
    private String examType;
    private String requestInfo;
    private String itemName;
    private BigDecimal itemPrice;
    private BigDecimal quantity;
    private String payOrderNo;
    private String payStatus;
    private String examState;
    private Long equipmentId;
    private String assignReason;
    private String examResult;
    private Long resultFileId;
    private Instant finishTime;
    private Long executorDoctorId;
    private Boolean cancelled;
    private String cancelReason;
    private Instant cancelledAt;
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

    public String getExamOrderNo() {
        return examOrderNo;
    }

    public void setExamOrderNo(String examOrderNo) {
        this.examOrderNo = examOrderNo;
    }

    public Long getExamRequestId() {
        return examRequestId;
    }

    public void setExamRequestId(Long examRequestId) {
        this.examRequestId = examRequestId;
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

    public Long getOrderingDoctorId() {
        return orderingDoctorId;
    }

    public void setOrderingDoctorId(Long orderingDoctorId) {
        this.orderingDoctorId = orderingDoctorId;
    }

    public Long getMedicalTechnologyId() {
        return medicalTechnologyId;
    }

    public void setMedicalTechnologyId(Long medicalTechnologyId) {
        this.medicalTechnologyId = medicalTechnologyId;
    }

    public String getExamType() {
        return examType;
    }

    public void setExamType(String examType) {
        this.examType = examType;
    }

    public String getRequestInfo() {
        return requestInfo;
    }

    public void setRequestInfo(String requestInfo) {
        this.requestInfo = requestInfo;
    }

    public String getItemName() {
        return itemName;
    }

    public void setItemName(String itemName) {
        this.itemName = itemName;
    }

    public BigDecimal getItemPrice() {
        return itemPrice;
    }

    public void setItemPrice(BigDecimal itemPrice) {
        this.itemPrice = itemPrice;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
    }

    public String getPayOrderNo() {
        return payOrderNo;
    }

    public void setPayOrderNo(String payOrderNo) {
        this.payOrderNo = payOrderNo;
    }

    public String getPayStatus() {
        return payStatus;
    }

    public void setPayStatus(String payStatus) {
        this.payStatus = payStatus;
    }

    public String getExamState() {
        return examState;
    }

    public void setExamState(String examState) {
        this.examState = examState;
    }

    public Long getEquipmentId() {
        return equipmentId;
    }

    public void setEquipmentId(Long equipmentId) {
        this.equipmentId = equipmentId;
    }

    public String getAssignReason() {
        return assignReason;
    }

    public void setAssignReason(String assignReason) {
        this.assignReason = assignReason;
    }

    public String getExamResult() {
        return examResult;
    }

    public void setExamResult(String examResult) {
        this.examResult = examResult;
    }

    public Long getResultFileId() {
        return resultFileId;
    }

    public void setResultFileId(Long resultFileId) {
        this.resultFileId = resultFileId;
    }

    public Instant getFinishTime() {
        return finishTime;
    }

    public void setFinishTime(Instant finishTime) {
        this.finishTime = finishTime;
    }

    public Long getExecutorDoctorId() {
        return executorDoctorId;
    }

    public void setExecutorDoctorId(Long executorDoctorId) {
        this.executorDoctorId = executorDoctorId;
    }

    public Boolean getCancelled() {
        return cancelled;
    }

    public void setCancelled(Boolean cancelled) {
        this.cancelled = cancelled;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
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

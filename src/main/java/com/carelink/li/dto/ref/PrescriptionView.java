package com.carelink.li.dto.ref;

import java.util.ArrayList;
import java.util.List;

/**
 * 沈组 SH-RX-06 返回的处方只读对象。本组不保存处方主数据。
 */
public class PrescriptionView {

    private String prescriptionId;
    private String prescriptionNo;
    private String registrationId;
    private String patientId;
    private String doctorId;
    private String departmentId;
    private String diagnosis;
    private String previousPrescriptionNo;
    private String pharmacyStatus;
    private String reviewResult;
    private String payOrderNo;
    private String payStatus;
    private String payerUserId;
    private String refundNo;
    private Integer version;
    private List<PrescriptionItemView> items = new ArrayList<PrescriptionItemView>();

    public String getPrescriptionId() {
        return prescriptionId;
    }

    public void setPrescriptionId(String prescriptionId) {
        this.prescriptionId = prescriptionId;
    }

    public String getPrescriptionNo() {
        return prescriptionNo;
    }

    public void setPrescriptionNo(String prescriptionNo) {
        this.prescriptionNo = prescriptionNo;
    }

    public String getRegistrationId() {
        return registrationId;
    }

    public void setRegistrationId(String registrationId) {
        this.registrationId = registrationId;
    }

    public String getPatientId() {
        return patientId;
    }

    public void setPatientId(String patientId) {
        this.patientId = patientId;
    }

    public String getDoctorId() {
        return doctorId;
    }

    public void setDoctorId(String doctorId) {
        this.doctorId = doctorId;
    }

    public String getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(String departmentId) {
        this.departmentId = departmentId;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public void setDiagnosis(String diagnosis) {
        this.diagnosis = diagnosis;
    }

    public String getPreviousPrescriptionNo() {
        return previousPrescriptionNo;
    }

    public void setPreviousPrescriptionNo(String previousPrescriptionNo) {
        this.previousPrescriptionNo = previousPrescriptionNo;
    }

    public String getPharmacyStatus() {
        return pharmacyStatus;
    }

    public void setPharmacyStatus(String pharmacyStatus) {
        this.pharmacyStatus = pharmacyStatus;
    }

    public String getReviewResult() {
        return reviewResult;
    }

    public void setReviewResult(String reviewResult) {
        this.reviewResult = reviewResult;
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

    public String getPayerUserId() {
        return payerUserId;
    }

    public void setPayerUserId(String payerUserId) {
        this.payerUserId = payerUserId;
    }

    public String getRefundNo() {
        return refundNo;
    }

    public void setRefundNo(String refundNo) {
        this.refundNo = refundNo;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public List<PrescriptionItemView> getItems() {
        return items;
    }

    public void setItems(List<PrescriptionItemView> items) {
        this.items = items;
    }
}

package com.carelink.li.dto.ref;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 沈组 SH-CHK-04 返回的药房签到只读对象，本组不建表。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PharmacyCheckInView {

    private String prescriptionNo;
    private String registrationId;
    private String patientId;
    private String patientName;
    private String checkInStatus;
    private String checkedInAt;
    private String pharmacyStatus;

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

    public String getPatientName() {
        return patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = patientName;
    }

    public String getCheckInStatus() {
        return checkInStatus;
    }

    public void setCheckInStatus(String checkInStatus) {
        this.checkInStatus = checkInStatus;
    }

    public String getCheckedInAt() {
        return checkedInAt;
    }

    public void setCheckedInAt(String checkedInAt) {
        this.checkedInAt = checkedInAt;
    }

    public String getPharmacyStatus() {
        return pharmacyStatus;
    }

    public void setPharmacyStatus(String pharmacyStatus) {
        this.pharmacyStatus = pharmacyStatus;
    }
}

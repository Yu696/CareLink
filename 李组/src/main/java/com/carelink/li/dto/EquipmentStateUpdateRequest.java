package com.carelink.li.dto;

public class EquipmentStateUpdateRequest {

    /** AVAILABLE / OFF_DUTY / MAINTENANCE */
    private String state;
    private Long dutyDoctorId;
    private String remark;

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public Long getDutyDoctorId() {
        return dutyDoctorId;
    }

    public void setDutyDoctorId(Long dutyDoctorId) {
        this.dutyDoctorId = dutyDoctorId;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}

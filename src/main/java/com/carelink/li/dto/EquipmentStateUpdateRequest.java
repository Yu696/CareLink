package com.carelink.li.dto;

public class EquipmentStateUpdateRequest {

    /** 是否在岗 */
    private Boolean onDuty;
    private Long dutyDoctorId;
    private String remark;

    public Boolean getOnDuty() {
        return onDuty;
    }

    public void setOnDuty(Boolean onDuty) {
        this.onDuty = onDuty;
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

package com.carelink.li.dto;

public class EquipmentStateQuery {

    private Long departmentId;
    private String equipType;
    private String state;
    private Boolean assignableOnly;

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getEquipType() {
        return equipType;
    }

    public void setEquipType(String equipType) {
        this.equipType = equipType;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public Boolean getAssignableOnly() {
        return assignableOnly;
    }

    public void setAssignableOnly(Boolean assignableOnly) {
        this.assignableOnly = assignableOnly;
    }
}

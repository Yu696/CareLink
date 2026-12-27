package com.carelink.li.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import com.carelink.li.api.EquipmentStateView;
import com.carelink.li.enums.EquipRuntimeState;

import java.time.Instant;

/**
 * 检查检验仪器。在岗字段沿用联合设计 onDuty。
 */
@TableName("medical_equipment")
public class MedicalEquipment implements EquipmentStateView {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String equipCode;
    private String equipName;
    private String equipType;
    /** IDLE / BUSY / MAINTENANCE */
    private String equipState;
    /** 是否在岗 */
    private Boolean onDuty;
    private Long dutyDoctorId;
    private Long departmentId;
    private String serviceZone;
    private String location;
    private Boolean enabled;
    private Instant createdAt;
    private Instant updatedAt;

    @Override
    public Long getEquipmentId() {
        return id;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Override
    public String getEquipCode() {
        return equipCode;
    }

    public void setEquipCode(String equipCode) {
        this.equipCode = equipCode;
    }

    @Override
    public String getEquipName() {
        return equipName;
    }

    public void setEquipName(String equipName) {
        this.equipName = equipName;
    }

    @Override
    public String getEquipType() {
        return equipType;
    }

    public void setEquipType(String equipType) {
        this.equipType = equipType;
    }

    @Override
    public String getEquipState() {
        return equipState;
    }

    public void setEquipState(String equipState) {
        this.equipState = equipState;
    }

    @Override
    public Boolean getOnDuty() {
        return onDuty;
    }

    @Override
    public void setOnDuty(Boolean onDuty) {
        this.onDuty = onDuty;
    }

    @Override
    public Long getDutyDoctorId() {
        return dutyDoctorId;
    }

    public void setDutyDoctorId(Long dutyDoctorId) {
        this.dutyDoctorId = dutyDoctorId;
    }

    @Override
    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getServiceZone() {
        return serviceZone;
    }

    public void setServiceZone(String serviceZone) {
        this.serviceZone = serviceZone;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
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

    @Override
    public boolean isAssignable() {
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        if (!Boolean.TRUE.equals(onDuty)) {
            return false;
        }
        return !EquipRuntimeState.MAINTENANCE.name().equals(equipState);
    }
}

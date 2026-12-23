package com.carelink.li.entity;

import com.carelink.li.api.EquipmentStateView;
import com.carelink.li.enums.EquipRuntimeState;
import com.carelink.li.enums.EquipmentWorkState;

import java.time.Instant;

/**
 * 检查检验仪器。原 onDuty 已转变为 state。
 */
public class MedicalEquipment implements EquipmentStateView {

    private Long id;
    private String equipCode;
    private String equipName;
    private String equipType;
    /** IDLE / BUSY / MAINTENANCE */
    private String equipState;
    /** AVAILABLE / OFF_DUTY / MAINTENANCE，替代原 onDuty */
    private String state;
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
    public EquipmentWorkState getState() {
        return EquipmentWorkState.fromCode(state);
    }

    public String getStateCode() {
        return state;
    }

    @Override
    public void setState(EquipmentWorkState workState) {
        if (workState == null) {
            this.state = null;
            return;
        }
        this.state = workState.name();
        syncRuntimeState(workState);
    }

    public void setStateCode(String state) {
        setState(EquipmentWorkState.fromCode(state));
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

    /**
     * 兼容旧 onDuty 读取：仅 AVAILABLE 视为在岗。
     */
    public Boolean getOnDuty() {
        EquipmentWorkState workState = getState();
        return workState != null && workState.asLegacyOnDuty();
    }

    @Override
    public boolean isAssignable() {
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        if (getState() != EquipmentWorkState.AVAILABLE) {
            return false;
        }
        return !EquipRuntimeState.MAINTENANCE.name().equals(equipState);
    }

    private void syncRuntimeState(EquipmentWorkState workState) {
        if (workState == EquipmentWorkState.MAINTENANCE) {
            this.equipState = EquipRuntimeState.MAINTENANCE.name();
            return;
        }
        if (EquipRuntimeState.MAINTENANCE.name().equals(this.equipState)
                && workState == EquipmentWorkState.AVAILABLE) {
            this.equipState = EquipRuntimeState.IDLE.name();
        }
    }
}

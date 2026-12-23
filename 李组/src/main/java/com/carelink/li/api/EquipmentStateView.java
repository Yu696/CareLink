package com.carelink.li.api;

import com.carelink.li.enums.EquipmentWorkState;

/**
 * 检查检验仪器状态接口。实体类实现本接口后对外暴露状态读写能力。
 */
public interface EquipmentStateView {

    Long getEquipmentId();

    String getEquipCode();

    String getEquipName();

    String getEquipType();

    String getEquipState();

    /**
     * 对外状态：AVAILABLE 可用 / OFF_DUTY 未在岗 / MAINTENANCE 维修。
     */
    EquipmentWorkState getState();

    void setState(EquipmentWorkState state);

    Long getDutyDoctorId();

    Long getDepartmentId();

    /**
     * 是否允许进入分诊候选：状态为可用，且运行状态不是维修。
     */
    boolean isAssignable();
}

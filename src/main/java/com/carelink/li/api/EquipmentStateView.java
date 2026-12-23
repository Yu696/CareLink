package com.carelink.li.api;

/**
 * 检查检验仪器状态接口。实体类实现本接口后对外暴露在岗与运行状态。
 */
public interface EquipmentStateView {

    Long getEquipmentId();

    String getEquipCode();

    String getEquipName();

    String getEquipType();

    String getEquipState();

    /**
     * 是否在岗。与联合设计 onDuty 对齐。
     */
    Boolean getOnDuty();

    void setOnDuty(Boolean onDuty);

    Long getDutyDoctorId();

    Long getDepartmentId();

    /**
     * 是否允许进入分诊候选：启用、在岗，且运行状态不是维修。
     */
    boolean isAssignable();
}

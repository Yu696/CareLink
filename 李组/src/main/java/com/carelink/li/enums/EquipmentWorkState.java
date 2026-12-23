package com.carelink.li.enums;

/**
 * 检查检验仪器对外状态。由原 onDuty 布尔值扩展而来。
 * AVAILABLE 可用；OFF_DUTY 未在岗；MAINTENANCE 维修。
 */
public enum EquipmentWorkState {
    AVAILABLE("可用"),
    OFF_DUTY("未在岗"),
    MAINTENANCE("维修");

    private final String label;

    EquipmentWorkState(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static EquipmentWorkState fromCode(String code) {
        if (code == null) {
            return null;
        }
        return EquipmentWorkState.valueOf(code.trim().toUpperCase());
    }

    /**
     * 兼容旧 onDuty：仅 AVAILABLE 视为在岗。
     */
    public boolean asLegacyOnDuty() {
        return this == AVAILABLE;
    }

    public static EquipmentWorkState fromLegacyOnDuty(boolean onDuty) {
        return onDuty ? AVAILABLE : OFF_DUTY;
    }
}

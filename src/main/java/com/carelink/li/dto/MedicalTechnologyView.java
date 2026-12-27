package com.carelink.li.dto;

import java.math.BigDecimal;

/** LI-CAT-01/02 共享的项目快照，不暴露单台仪器。 */
public record MedicalTechnologyView(
        String medicalTechnologyId, String techName, String techType, BigDecimal techPrice,
        String requiredEquipType, String departmentId, boolean enabled,
        boolean orderable, UnavailableReason unavailableReason) {

    public enum UnavailableReason {
        DISABLED, NO_EQUIPMENT, ALL_EQUIPMENT_MAINTENANCE, ALL_OFF_DUTY, ALL_UNAVAILABLE
    }
}

package org.carelink.yu.schedule.dto;

import java.math.BigDecimal;

/** LEVEL-03 / LEVEL-04 号别新增与更新入参。 */
public record LevelSaveRequest(
        String levelCode,
        String registrationLevelName,
        BigDecimal registrationFee,
        String description,
        Integer sortOrder
) {
}

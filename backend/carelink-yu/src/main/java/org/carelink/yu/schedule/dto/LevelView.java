package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.EnableStatus;

import java.math.BigDecimal;

/**
 * 号别视图（LEVEL-01～04 与 BASE-08 共用）。
 * Boxed Long 由全局 JacksonConfig 序列化为字符串，符合 05 文档约定。
 */
public record LevelView(
        Long registrationLevelId,
        String levelCode,
        String registrationLevelName,
        BigDecimal registrationFee,
        String description,
        Integer sortOrder,
        EnableStatus status
) {
}

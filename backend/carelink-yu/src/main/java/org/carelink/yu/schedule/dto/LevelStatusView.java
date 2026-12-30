package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.EnableStatus;

/** LEVEL-05 号别状态变更返回对象。 */
public record LevelStatusView(
        Long registrationLevelId,
        EnableStatus status
) {
}

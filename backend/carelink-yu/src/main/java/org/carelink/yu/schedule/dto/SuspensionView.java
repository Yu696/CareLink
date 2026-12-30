package org.carelink.yu.schedule.dto;

/** S039 单班停诊返回视图。 */
public record SuspensionView(
        Long suspensionId,
        Long scheduleId,
        int affectedOrderCount
) {
}

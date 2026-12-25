package org.carelink.yu.schedule.dto;

/** S021 提交智能排班生成任务入参。 */
public record GenerateRequest(
        Long ruleId,
        Long registrationLevelId,
        Integer version
) {
}

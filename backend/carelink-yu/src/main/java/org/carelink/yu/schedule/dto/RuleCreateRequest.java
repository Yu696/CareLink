package org.carelink.yu.schedule.dto;

/** S011 新增排班规则入参。 */
public record RuleCreateRequest(
        String name,
        Long departmentId,
        String weekCode,
        String contentText
) {
}

package org.carelink.yu.schedule.dto;

/** S012 更新排班规则入参（改原文自动清除旧解析）。 */
public record RuleUpdateRequest(
        String name,
        String contentText,
        Integer version
) {
}

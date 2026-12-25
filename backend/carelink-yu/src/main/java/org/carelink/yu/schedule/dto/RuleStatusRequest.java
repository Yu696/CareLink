package org.carelink.yu.schedule.dto;

/** S013 排班规则启停入参（含乐观锁 version）。 */
public record RuleStatusRequest(
        String status,
        Integer version
) {
}

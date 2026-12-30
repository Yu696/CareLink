package org.carelink.yu.schedule.dto;

import com.fasterxml.jackson.databind.JsonNode;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.RuleParseStatus;

/** S009～S014 排班规则视图（Rule）。 */
public record RuleView(
        Long ruleId,
        String name,
        Long departmentId,
        String weekCode,
        String contentText,
        RuleParseStatus parseStatus,
        String parseMessage,
        JsonNode parsedRule,
        EnableStatus status,
        Integer version
) {
}

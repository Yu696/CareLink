package org.carelink.yu.schedule.dto;

import com.fasterxml.jackson.databind.JsonNode;
import org.carelink.yu.schedule.enums.ScheduleTaskStatus;

/** S021 / S031 智能排班任务视图（Task）。 */
public record TaskView(
        Long taskId,
        Long weekPlanId,
        ScheduleTaskStatus status,
        String errorMessage,
        JsonNode resultSummary
) {
}

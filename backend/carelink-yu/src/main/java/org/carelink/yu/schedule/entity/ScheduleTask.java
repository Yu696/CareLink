package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.support.JsonNodeTypeHandler;
import org.carelink.yu.schedule.enums.ScheduleTaskStatus;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** SCH-E07 智能排班任务 · schedule_task */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "schedule_task", autoResultMap = true)
public class ScheduleTask extends BaseEntity {

    @TableField("week_plan_id")
    private Long weekPlanId;

    @TableField("week_plan_version")
    private Integer weekPlanVersion;

    @TableField("rule_id")
    private Long ruleId;

    @TableField("rule_version")
    private Integer ruleVersion;

    @TableField("engine_version")
    private String engineVersion;

    @TableField(value = "input_json", typeHandler = JsonNodeTypeHandler.class)
    private JsonNode inputJson;

    @TableField("status")
    private ScheduleTaskStatus status;

    @TableField("error_message")
    private String errorMessage;

    @TableField(value = "result_summary", typeHandler = JsonNodeTypeHandler.class)
    private JsonNode resultSummary;

    @TableField("started_at")
    private LocalDateTime startedAt;

    @TableField("finished_at")
    private LocalDateTime finishedAt;

    @TableField("created_by")
    private Long createdBy;
}

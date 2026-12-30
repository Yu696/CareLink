package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.support.JsonNodeTypeHandler;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.RuleParseStatus;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** SCH-E03 排班规则 · schedule_rule */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "schedule_rule", autoResultMap = true)
public class ScheduleRule extends BaseEntity {

    @TableField("name")
    private String name;

    @TableField("week_code")
    private String weekCode;

    @TableField("department_id")
    private Long departmentId;

    @TableField("content_text")
    private String contentText;

    @TableField(value = "parsed_rule", typeHandler = JsonNodeTypeHandler.class)
    private JsonNode parsedRule;

    @TableField("parse_status")
    private RuleParseStatus parseStatus;

    @TableField("parse_message")
    private String parseMessage;

    @TableField("model_version")
    private String modelVersion;

    @TableField("prompt_version")
    private String promptVersion;

    @TableField("ai_request_id")
    private String aiRequestId;

    @TableField("parsed_at")
    private LocalDateTime parsedAt;

    @TableField("status")
    private EnableStatus status;

    @TableField("version")
    private Integer version;

    @TableField("created_by")
    private Long createdBy;
}

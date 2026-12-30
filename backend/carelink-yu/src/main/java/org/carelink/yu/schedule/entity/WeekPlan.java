package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.WeekPlanSourceType;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.time.LocalDate;

/** SCH-E04 周计划 · week_plan */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("week_plan")
public class WeekPlan extends BaseEntity {

    @TableField("department_id")
    private Long departmentId;

    @TableField("week_code")
    private String weekCode;

    @TableField("start_date")
    private LocalDate startDate;

    @TableField("end_date")
    private LocalDate endDate;

    @TableField("source_type")
    private WeekPlanSourceType sourceType;

    @TableField("rule_id")
    private Long ruleId;

    @TableField("rule_version")
    private Integer ruleVersion;

    @TableField("import_record_id")
    private Long importRecordId;

    @TableField("status")
    private WeekPlanStatus status;

    @TableField("published_at")
    private LocalDateTime publishedAt;

    @TableField("published_by")
    private Long publishedBy;

    @TableField("cancelled_at")
    private LocalDateTime cancelledAt;

    @TableField("cancelled_by")
    private Long cancelledBy;

    @TableField("cancel_reason")
    private String cancelReason;

    @TableField("created_by")
    private Long createdBy;

    @TableField("version")
    private Integer version;

    @TableField("revision")
    private Integer revision;
}

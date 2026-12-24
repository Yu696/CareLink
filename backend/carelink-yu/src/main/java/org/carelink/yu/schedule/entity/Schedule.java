package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;

/** SCH-E05 医生排班 · schedule */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule")
public class Schedule extends BaseEntity {

    @TableField("week_plan_id")
    private Long weekPlanId;

    @TableField("doctor_id")
    private Long doctorId;

    @TableField("department_id")
    private Long departmentId;

    @TableField("room_id")
    private Long roomId;

    @TableField("shift_period_id")
    private Long shiftPeriodId;

    @TableField("work_date")
    private LocalDate workDate;

    @TableField("start_time")
    private LocalDateTime startTime;

    @TableField("end_time")
    private LocalDateTime endTime;

    @TableField("slot_duration_minutes")
    private Integer slotDurationMinutes;

    @TableField("capacity_per_slot")
    private Integer capacityPerSlot;

    @TableField("registration_level_id")
    private Long registrationLevelId;

    @TableField("registration_level_name")
    private String registrationLevelName;

    @TableField("registration_fee")
    private BigDecimal registrationFee;

    @TableField("status")
    private ScheduleStatus status;

    @TableField("remark")
    private String remark;

    @TableField("created_by")
    private Long createdBy;

    @TableField("version")
    private Integer version;
}

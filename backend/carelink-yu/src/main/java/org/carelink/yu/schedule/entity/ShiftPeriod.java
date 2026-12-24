package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.EnableStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalTime;

/** SCH-E02 班次模板 · shift_period */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("shift_period")
public class ShiftPeriod extends BaseEntity {

    @TableField("code")
    private String code;

    @TableField("name")
    private String name;

    @TableField("start_time")
    private LocalTime startTime;

    @TableField("end_time")
    private LocalTime endTime;

    @TableField("cross_day")
    private Boolean crossDay;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("status")
    private EnableStatus status;

    @TableField("remark")
    private String remark;
}

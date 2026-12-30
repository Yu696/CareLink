package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.SlotStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** SCH-E06 预约时段 · schedule_slot */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule_slot")
public class ScheduleSlot extends BaseEntity {

    @TableField("schedule_id")
    private Long scheduleId;

    @TableField("start_time")
    private LocalDateTime startTime;

    @TableField("end_time")
    private LocalDateTime endTime;

    @TableField("capacity")
    private Integer capacity;

    @TableField("booked_count")
    private Integer bookedCount;

    @TableField("held_count")
    private Integer heldCount;

    @TableField("status")
    private SlotStatus status;

    @TableField("version")
    private Integer version;

    /** 计算属性：capacity - bookedCount - heldCount，不落库。 */
    public int remainingCount() {
        int capacity = this.capacity == null ? 0 : this.capacity;
        int booked = this.bookedCount == null ? 0 : this.bookedCount;
        int held = this.heldCount == null ? 0 : this.heldCount;
        return capacity - booked - held;
    }
}

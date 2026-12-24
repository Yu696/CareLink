package org.carelink.yu.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.schedule.entity.ScheduleSlot;

@Mapper
public interface ScheduleSlotMapper extends BaseMapper<ScheduleSlot> {

    @Select("SELECT id, create_time, update_time, schedule_id, start_time, end_time, " +
            "capacity, booked_count, held_count, status, version " +
            "FROM schedule_slot WHERE id = #{slotId} FOR UPDATE")
    ScheduleSlot selectByIdForUpdate(@Param("slotId") Long slotId);
}

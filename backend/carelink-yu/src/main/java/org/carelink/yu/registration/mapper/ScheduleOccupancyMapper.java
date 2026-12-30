package org.carelink.yu.registration.mapper;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** REG-02 号源计数条件更新，见 04 第 6 节「号源与候补」。 */
@Mapper
public interface ScheduleOccupancyMapper {
    @Update("""
        UPDATE schedule_slot SET booked_count = booked_count + 1, version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND status = 'OPEN'
          AND booked_count + held_count < capacity AND start_time > #{now}
        """)
    int book(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId,
             @Param("now") LocalDateTime now);

    @Update("""
        UPDATE schedule_slot SET held_count = held_count + 1, version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND status = 'OPEN'
          AND booked_count + held_count < capacity AND start_time > #{now}
        """)
    int hold(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId,
             @Param("now") LocalDateTime now);

    @Update("""
        UPDATE schedule_slot SET booked_count = booked_count + 1, held_count = held_count - 1,
               version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND held_count > 0
          AND status IN ('OPEN', 'STOPPED') AND start_time > #{now}
        """)
    int accept(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId,
               @Param("now") LocalDateTime now);

    @Update("""
        UPDATE schedule_slot SET held_count = held_count - 1, version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND held_count > 0
        """)
    int releaseHold(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);

    @Update("""
        UPDATE schedule_slot SET booked_count = booked_count - 1, version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND booked_count > 0
        """)
    int releaseOrder(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);

    @Update("""
        UPDATE schedule_slot SET capacity = capacity + 1, booked_count = booked_count + 1,
               version = version + 1
        WHERE id = #{slotId} AND schedule_id = #{scheduleId} AND status = 'OPEN'
          AND booked_count + held_count <= capacity AND start_time > #{now}
        """)
    int add(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId,
            @Param("now") LocalDateTime now);
}

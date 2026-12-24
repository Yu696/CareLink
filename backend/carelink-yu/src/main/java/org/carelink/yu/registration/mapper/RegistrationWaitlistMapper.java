package org.carelink.yu.registration.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.registration.entity.RegistrationWaitlist;

@Mapper
public interface RegistrationWaitlistMapper extends BaseMapper<RegistrationWaitlist> {
    @Select("SELECT * FROM registration_waitlist WHERE id = #{id} FOR UPDATE")
    RegistrationWaitlist lockById(long id);

    @Select("""
        SELECT * FROM registration_waitlist
        WHERE schedule_id = #{scheduleId}
          AND type = 'WAIT_FOR_RELEASE'
          AND status = 'QUEUING'
          AND (target_slot_id IS NULL OR target_slot_id = #{slotId})
        ORDER BY create_time ASC, id ASC
        LIMIT 1
        """)
    RegistrationWaitlist findQueueHead(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);
}

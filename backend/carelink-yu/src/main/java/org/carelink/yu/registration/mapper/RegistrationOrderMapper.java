package org.carelink.yu.registration.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.registration.entity.RegistrationOrder;

@Mapper
public interface RegistrationOrderMapper extends BaseMapper<RegistrationOrder> {
    @Select("SELECT * FROM registration_order WHERE id = #{id} FOR UPDATE")
    RegistrationOrder lockById(long id);

    @Select("SELECT * FROM registration_order WHERE order_no = #{orderNo} FOR UPDATE")
    RegistrationOrder lockByOrderNo(String orderNo);

    @Select("SELECT * FROM registration_order WHERE order_no = #{orderNo}")
    RegistrationOrder findByOrderNo(String orderNo);

    @Select("SELECT * FROM registration_order WHERE user_id = #{userId} AND idempotency_key = #{key}")
    RegistrationOrder findByUserKey(@Param("userId") long userId, @Param("key") String key);

    @Select("SELECT COALESCE(MAX(queue_no), 0) FROM registration_order WHERE schedule_id = #{scheduleId}")
    int maxQueueNo(long scheduleId);

    @Select("""
        <script>
        SELECT COUNT(*) FROM registration_order
        WHERE patient_id = #{patientId}
          AND status IN ('PENDING_PAYMENT','RESERVED','CHECKED_IN','VISITED')
          AND start_time &lt; #{endTime} AND end_time &gt; #{startTime}
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """)
    int countActiveOverlap(@Param("patientId") long patientId,
                           @Param("startTime") LocalDateTime startTime,
                           @Param("endTime") LocalDateTime endTime,
                           @Param("excludeId") Long excludeId);
}

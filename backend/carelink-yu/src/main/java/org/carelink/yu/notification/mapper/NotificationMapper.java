package org.carelink.yu.notification.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.Collection;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.notification.entity.Notification;

@Mapper
public interface NotificationMapper extends BaseMapper<Notification> {
    @Select("""
        <script>
        SELECT COUNT(*) FROM sys_user
        WHERE deleted = 0 AND status = 'ENABLED' AND id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    int countEnabledUsers(@Param("ids") Collection<Long> ids);

    /** 只读查询缴费单归属与单号，用于给付款人补充 payOrderNo。 */
    @Select("SELECT user_id AS userId, pay_order_no AS payOrderNo FROM payment_order WHERE id = #{bizId}")
    PaymentRef findPaymentRef(long bizId);

    record PaymentRef(Long userId, String payOrderNo) {}
}

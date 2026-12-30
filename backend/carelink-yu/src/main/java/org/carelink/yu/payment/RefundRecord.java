package org.carelink.yu.payment;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PAY-E04 全额模拟退款记录，每笔成功支付最多一条。 */
@Getter
@Setter
@TableName("refund_record")
public class RefundRecord extends BaseEntity {
    private String refundNo;
    private Long orderId;
    private Long transactionId;
    private BigDecimal refundAmount;
    private String reasonCode;
    private String reasonDesc;
    private String status;
    private Long appliedBy;
    private Instant refundedAt;
}

package org.carelink.yu.payment;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PAY-E03 模拟支付流水，只记录成功交易。 */
@Getter
@Setter
@TableName("payment_transaction")
public class PaymentTransaction extends BaseEntity {
    private String transactionNo;
    private Long orderId;
    private String channel;
    private BigDecimal amount;
    private String status;
    private Instant paidAt;
}

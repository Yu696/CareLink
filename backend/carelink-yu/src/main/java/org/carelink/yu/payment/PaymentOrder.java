package org.carelink.yu.payment;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PAY-E01 缴费单。表结构见 database/migration/V10__create_payment_tables.sql。 */
@Getter
@Setter
@TableName("payment_order")
public class PaymentOrder extends BaseEntity {
    private String payOrderNo;
    private String bizType;
    private String bizOrderNo;
    private Long userId;
    private Long patientId;
    private String title;
    private BigDecimal amount;
    private BigDecimal paidAmount;
    private BigDecimal refundedAmount;
    private String status;
    private Instant paidAt;
    private Instant closedAt;
    private Integer version;
}

package org.carelink.yu.payment;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PAY-E02 费用明细快照。 */
@Getter
@Setter
@TableName("payment_order_item")
public class PaymentOrderItem extends BaseEntity {
    private Long orderId;
    private String itemType;
    private String itemName;
    private BigDecimal unitPrice;
    private BigDecimal quantity;
    private BigDecimal amount;
    private Long sourceId;
}

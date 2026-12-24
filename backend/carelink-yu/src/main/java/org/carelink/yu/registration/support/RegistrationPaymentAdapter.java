package org.carelink.yu.registration.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.payment.RegistrationPaymentPort;
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.enums.OrderStatus;
import org.carelink.yu.registration.enums.PayStatus;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.carelink.yu.registration.service.RegistrationOrderService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 为缴费 OP-06 流程提供挂号时段校验与 REG-05 确认收款。 */
@Component
@Profile("!demo")
@RequiredArgsConstructor
public class RegistrationPaymentAdapter implements RegistrationPaymentPort {
    private final RegistrationOrderMapper orders;
    private final RegistrationOrderService orderService;

    @Override
    public void assertRegistrationPayable(String orderNo) {
        RegistrationOrder order = orderNo == null ? null : orders.findByOrderNo(orderNo);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (!OrderStatus.PENDING_PAYMENT.name().equals(order.getStatus())
                || !PayStatus.UNPAID.name().equals(order.getPayStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "挂号单不是待支付状态");
        }
        if (!order.getStartTime().isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "就诊时段已开始，不能支付");
        }
    }

    @Override
    public void confirmPayment(String orderNo, String payOrderNo, BigDecimal paidAmount, Instant paidAt) {
        orderService.confirmPayment(orderNo, payOrderNo, paidAmount, paidAt);
    }
}

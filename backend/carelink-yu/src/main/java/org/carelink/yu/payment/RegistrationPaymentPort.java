package org.carelink.yu.payment;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 挂号缴费流程协作端口（与预约挂号模块 REG 同应用）。OP-06 流程层在本地事务内调用；
 * 预约挂号模块交付 REG-05 confirmPayment 与时段校验后提供实现，缴费实现不反向注入预约实现。
 */
public interface RegistrationPaymentPort {
    /** OP-06 支付前核对挂号单待支付且时段未开始；不满足时抛出业务异常阻止支付。 */
    void assertRegistrationPayable(String orderNo);

    /** REG-05：确认挂号收款，将挂号单置 RESERVED、payStatus=PAID。 */
    void confirmPayment(String orderNo, String payOrderNo, BigDecimal paidAmount, Instant paidAt);
}

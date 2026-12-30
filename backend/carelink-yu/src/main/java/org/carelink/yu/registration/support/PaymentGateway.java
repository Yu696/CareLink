package org.carelink.yu.registration.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 缴费模块组内方法 PAY-01 / PAY-03 / PAY-04 的适配端口，由 PaymentServiceGateway 接入真实实现。
 */
public interface PaymentGateway {
    record Item(Long sourceId, String itemType, String itemName,
                BigDecimal unitPrice, BigDecimal quantity, BigDecimal amount) {}

    record CreateCommand(String bizType, String bizOrderNo, Long userId, Long patientId,
                         String title, BigDecimal amount, List<Item> items) {}

    record Created(String payOrderNo, String bizType, String bizOrderNo,
                   BigDecimal amount, String status) {}

    record Closed(String payOrderNo, String status, Instant closedAt) {}

    record Refunded(String refundNo, String payOrderNo, BigDecimal refundAmount,
                    Instant refundedAt, String status) {}

    Created createOrder(CreateCommand command);

    Closed closeUnpaid(String payOrderNo, String bizType, String bizOrderNo, Long actorUserId);

    Refunded refundFull(String payOrderNo, String bizType, String bizOrderNo,
                         String reasonCode, String reason, Long actorUserId);
}

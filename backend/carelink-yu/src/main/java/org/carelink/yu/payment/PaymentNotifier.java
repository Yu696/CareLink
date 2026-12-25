package org.carelink.yu.payment;

import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 缴费通知发送：提交后发送，失败不阻断主流程；BASE-09 未接入时只记录日志。 */
@Component
@RequiredArgsConstructor
public class PaymentNotifier {
    private static final Logger log = LoggerFactory.getLogger(PaymentNotifier.class);

    private final ObjectProvider<PaymentNotificationPort> port;

    public void orderCreated(long userId, String bizType, Long orderId, String payOrderNo) {
        afterCommit(() -> send(userId, "PAYMENT_CREATED", Map.of("payOrderNo", payOrderNo), bizType, orderId));
    }

    public void paymentSuccess(long userId, String bizType, Long orderId, String payOrderNo) {
        afterCommit(() -> send(userId, "PAYMENT_SUCCESS", Map.of("payOrderNo", payOrderNo), bizType, orderId));
    }

    public void refundSuccess(long userId, String bizType, Long orderId, String payOrderNo, String refundNo) {
        afterCommit(() -> send(userId, "REFUND_SUCCESS",
                Map.of("payOrderNo", payOrderNo, "refundNo", refundNo), bizType, orderId));
    }

    private void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeRun(task);
                }
            });
        } else {
            safeRun(task);
        }
    }

    private void safeRun(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.warn("Payment notification failed: {}", e.getClass().getSimpleName());
        }
    }

    private void send(long userId, String templateCode, Map<String, Object> params, String bizType, Long bizId) {
        PaymentNotificationPort target = port.getIfAvailable();
        if (target == null) {
            log.info("Payment notification skipped (BASE-09 not wired): template={} bizType={} bizId={}",
                    templateCode, bizType, bizId);
            return;
        }
        target.send(userId, templateCode, params, bizType, bizId);
    }
}

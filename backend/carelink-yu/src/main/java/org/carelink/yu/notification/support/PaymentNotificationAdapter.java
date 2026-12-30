package org.carelink.yu.notification.support;

import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.notification.service.NotificationService;
import org.carelink.yu.payment.PaymentNotificationPort;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 缴费模块通过 BASE-09 发送站内通知；bizType 统一记录为 PAYMENT，bizId 为缴费单主键。 */
@Component
@Profile("!demo")
@RequiredArgsConstructor
public class PaymentNotificationAdapter implements PaymentNotificationPort {
    private final NotificationService notifications;

    @Override
    public void send(long userId, String templateCode, Map<String, Object> params, String bizType, Long bizId) {
        notifications.send(List.of(userId), templateCode, params, "PAYMENT", bizId);
    }
}

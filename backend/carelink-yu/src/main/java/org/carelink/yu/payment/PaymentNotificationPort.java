package org.carelink.yu.payment;

import java.util.Map;

/** 站内通知端口（BASE-09 NotificationService.send），由通知模块提供实现后自动接入。 */
public interface PaymentNotificationPort {
    void send(long userId, String templateCode, Map<String, Object> params, String bizType, Long bizId);
}

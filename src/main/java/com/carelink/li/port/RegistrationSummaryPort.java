package com.carelink.li.port;

import com.carelink.li.dto.ref.RegistrationSummaryView;

/**
 * 余组 R035 挂号摘要查询端口：GET /internal/v1/registration/orders/{registrationId}/summary。
 * <p>李组只读取挂号账号账号 ID（userId）用于药费付款账号自动带入；
 * 返回 null 表示余组不存在该挂号，网络/协议失败必须抛 UNAVAILABLE。</p>
 */
public interface RegistrationSummaryPort {

    RegistrationSummaryView getSummary(String registrationId, String patientId);
}

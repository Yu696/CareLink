package com.carelink.li.port;

import com.carelink.li.dto.ref.PharmacyCheckInView;

/**
 * 沈组 SH-CHK-04 药房签到查询适配端口：GET /internal/shen/v1/prescriptions/{prescriptionNo}/check-in。
 * <p>尚未有可调用的沈组服务地址与鉴权方式，本组只定义端口契约，真实 HTTP 适配器等联调信息明确后再实现。
 * 返回 null 表示对方明确不存在该处方签到；网络/协议失败应抛出 BizException(ErrorCode.UNAVAILABLE)，
 * 不得以空对象冒充未签到或已签到。</p>
 */
public interface PharmacyCheckInPort {

    PharmacyCheckInView getCheckIn(String prescriptionNo);
}

package com.carelink.li.port;

import com.carelink.li.dto.PharmacyStatusWriteback;

/**
 * 沈组 SH-RX-07 药房状态回写端口：
 * POST /internal/shen/v1/prescriptions/{prescriptionNo}/pharmacy-status。
 * <p>成功返回（HTTP 200 / 业务 code 200）；幂等重放、过期回写 409、未知结果等由真实适配器转换成
 * BizException。本组调用方在本地事务内调用本端口：端口抛出异常会回滚本地事务，保证重试可以重放。</p>
 */
public interface PrescriptionWritebackPort {

    /**
     * @param idempotencyKey 透传的幂等键（SH-RX-07 同样按原键保证重复回写返回原结果）
     */
    void writePharmacyStatus(String prescriptionNo, PharmacyStatusWriteback request, String idempotencyKey);
}

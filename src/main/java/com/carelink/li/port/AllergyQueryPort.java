package com.carelink.li.port;

import com.carelink.li.dto.ref.AllergyView;

/**
 * 沈组 SH-EMR-01 过敏史只读端口：GET /internal/shen/v1/patients/{patientId}/allergies。
 * <p>真实适配器必须携带 purpose=PHARMACY_REVIEW、registrationId 与可信操作人服务上下文。
 * 返回 null 或抛 BizException 均视为「未获取」，调用方绝不能当作无过敏。</p>
 */
public interface AllergyQueryPort {

    AllergyView getAllergies(String patientId, String registrationId, String purpose);
}

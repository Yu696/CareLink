package com.carelink.li.port;

import com.carelink.li.dto.ref.PrescriptionView;

/**
 * 沈组 SH-RX-06 处方只读适配端口：GET /internal/shen/v1/prescriptions/{prescriptionNo}。
 * <p>处方主数据归沈组，本组只读取 projection，不创建也不修改处方行。</p>
 */
public interface PrescriptionQueryPort {

    /** 返回 null 表示沈组明确返回不存在；外部失败应抛出 BizException(ErrorCode.UNAVAILABLE)。 */
    PrescriptionView getPrescription(String prescriptionNo);
}

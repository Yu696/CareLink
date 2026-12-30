package com.carelink.li.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 沈组门诊开方前审核入参。保存前尚无处方号，由沈组提交挂号、患者、医生、诊断和拟开明细。
 */
public record PrescriptionAdviceRequest(String registrationId,
                                        String patientId,
                                        String doctorId,
                                        String diagnosis,
                                        String previousPrescriptionNo,
                                        List<Item> items) {

    public record Item(String drugId, String drugUsage, BigDecimal drugNumber) {
    }
}

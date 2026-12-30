package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PayerAccountView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.dto.ref.RegistrationSummaryView;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.RegistrationSummaryPort;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * 药费付款账号自动匹配。
 * <p>优先使用沈组处方上已经记录的付款账号；没有时读取余组 R035 挂号摘要中的挂号账号 userId。
 * 这里只给出建议值，最终是否有权为该患者付款仍由余组 PAY-C01 按患者关系实时校验；
 * 任何人都不能把 patientId、手机号或医护账号当作付款账号来用。</p>
 */
@Service
public class PharmacyPayerService {

    private static final Pattern ACCOUNT_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final PrescriptionQueryPort prescriptionQueryPort;
    private final RegistrationSummaryPort registrationSummaryPort;

    public PharmacyPayerService(PrescriptionQueryPort prescriptionQueryPort,
                                RegistrationSummaryPort registrationSummaryPort) {
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.registrationSummaryPort = registrationSummaryPort;
    }

    /**
     * 查询可用于当前处方药费单的付款账号。无法匹配时返回 available=false，不抛异常。
     */
    public PayerAccountView resolve(String rawPrescriptionNo) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(rawPrescriptionNo);
        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null
                && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }

        String recorded = accountIdOrNull(prescription.getPayerUserId(), "处方付款账号");
        if (recorded != null) {
            return new PayerAccountView(prescriptionNo, recorded, "PRESCRIPTION", true);
        }

        long registrationId = PharmacyRules.parseUpstreamLong(
                prescription.getRegistrationId(), "registrationId");
        long patientId = PharmacyRules.parseUpstreamLong(prescription.getPatientId(), "patientId");
        RegistrationSummaryView summary = registrationSummaryPort.getSummary(
                String.valueOf(registrationId), String.valueOf(patientId));
        if (summary == null) {
            return new PayerAccountView(prescriptionNo, null, null, false);
        }
        if (summary.getRegistrationId() != null
                && !String.valueOf(registrationId).equals(summary.getRegistrationId().strip())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组挂号响应与处方挂号不一致");
        }
        if (summary.getPatientId() != null
                && !String.valueOf(patientId).equals(summary.getPatientId().strip())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组挂号响应与处方患者不一致");
        }

        String fromRegistration = accountIdOrNull(summary.getUserId(), "挂号账号");
        if (fromRegistration == null) {
            return new PayerAccountView(prescriptionNo, null, null, false);
        }
        return new PayerAccountView(prescriptionNo, fromRegistration, "REGISTRATION", true);
    }

    private static String accountIdOrNull(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        if (!ACCOUNT_ID.matcher(value).matches()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组返回的" + label + "格式不合法");
        }
        return value;
    }
}

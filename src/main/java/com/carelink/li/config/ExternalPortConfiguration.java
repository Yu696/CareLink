package com.carelink.li.config;

import com.carelink.li.client.HttpAiStructuredAdapter;
import com.carelink.li.client.HttpAllergyQueryAdapter;
import com.carelink.li.client.HttpEmrSummaryAdapter;
import com.carelink.li.client.HttpExamExecutionWritebackAdapter;
import com.carelink.li.client.HttpPaymentAdapter;
import com.carelink.li.client.HttpPharmacyCheckInAdapter;
import com.carelink.li.client.HttpPharmacyCheckInListAdapter;
import com.carelink.li.client.HttpPharmacyReviewAiAdapter;
import com.carelink.li.client.HttpPrescriptionQueryAdapter;
import com.carelink.li.client.HttpPrescriptionWritebackAdapter;
import com.carelink.li.client.HttpRegistrationSummaryAdapter;
import com.carelink.li.client.HttpStaffDirectoryAdapter;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.EmrSummaryPort;
import com.carelink.li.port.ExamExecutionWritebackPort;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PharmacyCheckInListPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import com.carelink.li.port.RegistrationSummaryPort;
import com.carelink.li.port.StaffDirectoryPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 跨组端口：基地址和 token 配齐后走 HTTP；否则返回「尚未配置」（HTTP 503），不伪造成功。
 */
@Configuration
@EnableConfigurationProperties(CareLinkClientProperties.class)
public class ExternalPortConfiguration {

    @Bean
    public AiStructuredPort aiStructuredPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getAi().configured()) {
            return new HttpAiStructuredAdapter(properties, objectMapper);
        }
        return (requestId, sceneCode, input) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 AI-002 适配器尚未配置");
        };
    }

    @Bean
    public PharmacyCheckInPort pharmacyCheckInPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpPharmacyCheckInAdapter(properties, objectMapper);
        }
        return prescriptionNo -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-CHK-04 药房签到查询适配器尚未配置");
        };
    }

    @Bean
    public PharmacyCheckInListPort pharmacyCheckInListPort(CareLinkClientProperties properties,
                                                           ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpPharmacyCheckInListAdapter(properties, objectMapper);
        }
        return (page, size) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表适配器尚未配置");
        };
    }

    @Bean
    public RegistrationSummaryPort registrationSummaryPort(CareLinkClientProperties properties,
                                                           ObjectMapper objectMapper) {
        if (properties.getYu().configured()) {
            return new HttpRegistrationSummaryAdapter(properties, objectMapper);
        }
        return (registrationId, patientId) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组挂号摘要查询适配器尚未配置");
        };
    }

    @Bean
    public PrescriptionQueryPort prescriptionQueryPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpPrescriptionQueryAdapter(properties, objectMapper);
        }
        return prescriptionNo -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-RX-06 处方查询适配器尚未配置");
        };
    }

    @Bean
    public StaffDirectoryPort staffDirectoryPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getYu().configured()) {
            return new HttpStaffDirectoryAdapter(properties, objectMapper);
        }
        return (doctorId, roleCode, departmentId) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 COM-07 人员目录查询适配器尚未配置");
        };
    }

    @Bean
    public PrescriptionWritebackPort prescriptionWritebackPort(CareLinkClientProperties properties,
                                                                ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpPrescriptionWritebackAdapter(properties, objectMapper);
        }
        return (prescriptionNo, request, idempotencyKey) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-RX-07 药房状态回写适配器尚未配置");
        };
    }

    @Bean
    public AllergyQueryPort allergyQueryPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpAllergyQueryAdapter(properties, objectMapper);
        }
        return (patientId, registrationId, purpose) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-EMR-01 过敏史查询适配器尚未配置");
        };
    }

    @Bean
    public EmrSummaryPort emrSummaryPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpEmrSummaryAdapter(properties, objectMapper);
        }
        return registrationId -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-EMR-02 病历摘要查询适配器尚未配置");
        };
    }

    @Bean
    public ExamExecutionWritebackPort examExecutionWritebackPort(CareLinkClientProperties properties,
                                                                ObjectMapper objectMapper) {
        if (properties.getShen().configured()) {
            return new HttpExamExecutionWritebackAdapter(properties, objectMapper);
        }
        return (examRequestId, payload, idempotencyKey) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-EXAM-05 检查执行回写适配器尚未配置");
        };
    }

    @Bean
    public PharmacyReviewAiPort pharmacyReviewAiPort(AiStructuredPort aiStructuredPort, ObjectMapper objectMapper,
                                                     CareLinkClientProperties properties) {
        if (properties.getAi().configured()) {
            return new HttpPharmacyReviewAiAdapter(aiStructuredPort, objectMapper);
        }
        return request -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 AI-002 PHARMACY_REVIEW 审方适配器尚未配置");
        };
    }

    @Bean
    public PaymentPort paymentPort(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        if (properties.getYu().configured()) {
            return new HttpPaymentAdapter(properties, objectMapper);
        }
        return new PaymentPort() {
            @Override
            public com.carelink.li.dto.PaymentCreateResult createOrder(
                    com.carelink.li.dto.PaymentCreateRequest request, String idempotencyKey) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C01 药费建单适配器尚未配置");
            }

            @Override
            public com.carelink.li.dto.PaymentOrderView getOrder(String payOrderNo) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C02 缴费单查询适配器尚未配置");
            }

            @Override
            public com.carelink.li.dto.PaymentRefundResult refund(
                    com.carelink.li.dto.PaymentRefundRequest request, String idempotencyKey) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C03 退款适配器尚未配置");
            }

            @Override
            public com.carelink.li.dto.PaymentCloseResult closeOrder(
                    com.carelink.li.dto.PaymentCloseRequest request, String idempotencyKey) {
                throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C04 关单适配器尚未配置");
            }
        };
    }
}

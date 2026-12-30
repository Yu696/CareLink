package com.carelink.li.controller;

import com.carelink.li.mapper.AiInvokeLogMapper;
import com.carelink.li.mapper.PharmacyDispenseItemMapper;
import com.carelink.li.mapper.PharmacyDispenseMapper;
import com.carelink.li.mapper.PharmacyReviewMapper;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PaymentPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.carelink.li.port.PrescriptionWritebackPort;
import com.carelink.li.port.RegistrationSummaryPort;
import com.carelink.li.service.PharmacyDispenseService;
import com.carelink.li.service.PharmacyPaymentService;
import com.carelink.li.service.PharmacyPayerService;
import com.carelink.li.service.PharmacyPrescriptionService;
import com.carelink.li.service.PharmacyReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审方/缴费/发药相关 Mapper/Service/Controller 与默认未配置端口全部装配成功（不访问数据库与外部服务）。
 */
@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
class PharmacyWorkflowWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void reviewPaymentDispenseBeansAndPendingPortsAreRegistered() {
        assertThat(context.getBean(PharmacyReviewMapper.class)).isNotNull();
        assertThat(context.getBean(AiInvokeLogMapper.class)).isNotNull();
        assertThat(context.getBean(PharmacyDispenseMapper.class)).isNotNull();
        assertThat(context.getBean(PharmacyDispenseItemMapper.class)).isNotNull();
        assertThat(context.getBean(PharmacyReviewService.class)).isNotNull();
        assertThat(context.getBean(PharmacyPaymentService.class)).isNotNull();
        assertThat(context.getBean(PharmacyPayerService.class)).isNotNull();
        assertThat(context.getBean(PharmacyPrescriptionService.class)).isNotNull();
        assertThat(context.getBean(PharmacyDispenseService.class)).isNotNull();
        assertThat(context.getBean(PharmacyReviewController.class)).isNotNull();
        assertThat(context.getBean(PharmacyPaymentController.class)).isNotNull();
        assertThat(context.getBean(PharmacyPayerController.class)).isNotNull();
        assertThat(context.getBean(PharmacyPrescriptionController.class)).isNotNull();
        assertThat(context.getBean(PharmacyDispenseController.class)).isNotNull();
        assertThat(context.getBean(PrescriptionWritebackPort.class)).isNotNull();
        assertThat(context.getBean(AllergyQueryPort.class)).isNotNull();
        assertThat(context.getBean(PharmacyReviewAiPort.class)).isNotNull();
        assertThat(context.getBean(PaymentPort.class)).isNotNull();
        assertThat(context.getBean(RegistrationSummaryPort.class)).isNotNull();
    }
}

package com.carelink.li.controller;

import com.carelink.li.mapper.AiDiagnosisAdviceMapper;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.mapper.ExamQueueMapper;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.EmrSummaryPort;
import com.carelink.li.port.ExamExecutionWritebackPort;
import com.carelink.li.service.DiagnosisAdviceService;
import com.carelink.li.service.ExamAssignService;
import com.carelink.li.service.PrescriptionAdviceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
class AiModuleWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void aiModuleBeansAreRegistered() {
        assertThat(context.getBean(ExamExecutionMapper.class)).isNotNull();
        assertThat(context.getBean(ExamQueueMapper.class)).isNotNull();
        assertThat(context.getBean(AiDiagnosisAdviceMapper.class)).isNotNull();
        assertThat(context.getBean(ExamAssignService.class)).isNotNull();
        assertThat(context.getBean(DiagnosisAdviceService.class)).isNotNull();
        assertThat(context.getBean(ExamAssignController.class)).isNotNull();
        assertThat(context.getBean(DiagnosisAdviceController.class)).isNotNull();
        assertThat(context.getBean(PrescriptionAdviceService.class)).isNotNull();
        assertThat(context.getBean(PrescriptionAdviceController.class)).isNotNull();
        assertThat(context.getBean(AiStructuredPort.class)).isNotNull();
        assertThat(context.getBean(EmrSummaryPort.class)).isNotNull();
        assertThat(context.getBean(ExamExecutionWritebackPort.class)).isNotNull();
    }
}

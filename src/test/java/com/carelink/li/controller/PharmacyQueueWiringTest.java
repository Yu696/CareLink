package com.carelink.li.controller;

import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacistMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PharmacyCheckInListPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.StaffDirectoryPort;
import com.carelink.li.service.IdempotencyService;
import com.carelink.li.service.PharmacistQualificationService;
import com.carelink.li.service.PharmacyQueueService;
import com.carelink.li.service.PharmacyWaitingListService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 药房队列相关 Mapper/Service/Controller/跨组端口在默认配置下完成装配（不访问数据库与外部服务）。
 */
@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
class PharmacyQueueWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void pharmacyQueueBeansAndPendingExternalPortsAreRegistered() {
        assertThat(context.getBean(PharmacyQueueMapper.class)).isNotNull();
        assertThat(context.getBean(PharmacistMapper.class)).isNotNull();
        assertThat(context.getBean(IdempotencyRecordMapper.class)).isNotNull();
        assertThat(context.getBean(IdempotencyService.class)).isNotNull();
        assertThat(context.getBean(PharmacistQualificationService.class)).isNotNull();
        assertThat(context.getBean(PharmacyQueueService.class)).isNotNull();
        assertThat(context.getBean(PharmacyWaitingListService.class)).isNotNull();
        assertThat(context.getBean(PharmacyQueueController.class)).isNotNull();
        assertThat(context.getBean(PharmacyCheckInPort.class)).isNotNull();
        assertThat(context.getBean(PharmacyCheckInListPort.class)).isNotNull();
        assertThat(context.getBean(PrescriptionQueryPort.class)).isNotNull();
        assertThat(context.getBean(StaffDirectoryPort.class)).isNotNull();
    }
}

package com.carelink.li.controller;

import com.carelink.li.common.TraceFilter;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.DrugInteractionMapper;
import com.carelink.li.mapper.DrugStockInMapper;
import com.carelink.li.service.DrugService;
import com.carelink.li.service.DrugImportService;
import com.carelink.li.service.DrugStockInService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 确认 Mapper 已被 MyBatis 扫描、真实 Service 与 Controller 均完成装配（不访问数据库）。
 */
@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only"})
class DrugWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void mappersServiceControllerAndFilterAreRegistered() {
        assertThat(context.getBean(DrugInfoMapper.class)).isNotNull();
        assertThat(context.getBean(DrugInteractionMapper.class)).isNotNull();
        assertThat(context.getBean(DrugStockInMapper.class)).isNotNull();
        assertThat(context.getBean(DrugService.class)).isNotNull();
        assertThat(context.getBean(DrugImportService.class)).isNotNull();
        assertThat(context.getBean(DrugStockInService.class)).isNotNull();
        assertThat(context.getBean(DrugController.class)).isNotNull();
        assertThat(context.getBean(TraceFilter.class)).isNotNull();
        assertThat(context.getBeansOfType(org.apache.ibatis.session.SqlSessionFactory.class)).isNotEmpty();
    }
}

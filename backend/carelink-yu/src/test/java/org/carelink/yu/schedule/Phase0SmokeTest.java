package org.carelink.yu.schedule;

import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ImportRecordMapper;
import org.carelink.yu.schedule.mapper.RegistrationLevelMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.mapper.ScheduleRuleMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.mapper.ScheduleTaskMapper;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.mapper.WeekPlanMapper;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 0 冒烟测试：对齐组长工程后，验证 9 个排班 Mapper 可读个人库演示数据，
 * 且组长提供的 SecurityUtils / Spring Security 登录态与错误响应可被业务测试复用。
 */
class Phase0SmokeTest extends AbstractDbIntegrationTest {

    @Autowired
    private RegistrationLevelMapper registrationLevelMapper;
    @Autowired
    private ClinicRoomMapper clinicRoomMapper;
    @Autowired
    private ShiftPeriodMapper shiftPeriodMapper;
    @Autowired
    private ScheduleRuleMapper scheduleRuleMapper;
    @Autowired
    private WeekPlanMapper weekPlanMapper;
    @Autowired
    private ScheduleMapper scheduleMapper;
    @Autowired
    private ScheduleSlotMapper scheduleSlotMapper;
    @Autowired
    private ScheduleTaskMapper scheduleTaskMapper;
    @Autowired
    private ImportRecordMapper importRecordMapper;

    @Test
    void allNineMappersAreWired() {
        assertThat(registrationLevelMapper).isNotNull();
        assertThat(clinicRoomMapper).isNotNull();
        assertThat(shiftPeriodMapper).isNotNull();
        assertThat(scheduleRuleMapper).isNotNull();
        assertThat(weekPlanMapper).isNotNull();
        assertThat(scheduleMapper).isNotNull();
        assertThat(scheduleSlotMapper).isNotNull();
        assertThat(scheduleTaskMapper).isNotNull();
        assertThat(importRecordMapper).isNotNull();
    }

    @Test
    void registrationLevelSeedIsReadableWithEnumsAndDecimal() {
        RegistrationLevel level = registrationLevelMapper.selectById(301L);
        assertThat(level).isNotNull();
        assertThat(level.getLevelCode()).isEqualTo("NORMAL");
        assertThat(level.getRegistrationLevelName()).isEqualTo("普通号");
        assertThat(level.getRegistrationFee()).isEqualByComparingTo("10.00");
        assertThat(level.getStatus()).isEqualTo(EnableStatus.ENABLED);
        assertThat(level.getDeleted()).isFalse();
    }

    @Test
    void basicSeedTablesAreQueryable() {
        assertThat(registrationLevelMapper.selectCount(null)).isEqualTo(3);
        assertThat(clinicRoomMapper.selectCount(null)).isGreaterThanOrEqualTo(3);
        assertThat(shiftPeriodMapper.selectCount(null)).isEqualTo(2);
        assertThat(scheduleRuleMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
        assertThat(weekPlanMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
        assertThat(scheduleMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
        assertThat(scheduleSlotMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
        assertThat(scheduleTaskMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
        assertThat(importRecordMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
    }

    @Test
    void adminCanAccessProtectedEndpointWithInjectedLogin() throws Exception {
        mockMvc.perform(get("/api/v1/roles").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(11))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void anonymousAndNonAdminAreRejectedByTeamSecurity() throws Exception {
        mockMvc.perform(get("/api/v1/roles")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/roles").with(asDoctor(1003L))).andExpect(status().isForbidden());
    }
}

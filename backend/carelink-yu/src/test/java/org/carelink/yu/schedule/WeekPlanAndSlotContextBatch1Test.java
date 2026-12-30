package org.carelink.yu.schedule;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.yu.schedule.dto.SlotContext;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.entity.ScheduleSlot;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.mapper.RegistrationLevelMapper;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.service.ScheduleInternalService;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.carelink.yu.schedule.support.ScheduleException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 第一批联调集成测试：S017（创建周计划）、S020（手排切分时段）、S022（发布周计划）与 SCH-01（getSlotContext）。
 */
class WeekPlanAndSlotContextBatch1Test extends AbstractDbIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ScheduleSlotMapper scheduleSlotMapper;

    @Autowired
    private RegistrationLevelMapper registrationLevelMapper;

    @Autowired
    private ScheduleInternalService scheduleInternalService;

    @Test
    void nonAdminCannotCallS017S020S022() throws Exception {
        String s017Body = objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W02"));
        mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .header("Idempotency-Key", "auth-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(s017Body))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asDoctor(1003L))
                        .header("Idempotency-Key", "auth-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(s017Body))
                .andExpect(status().isForbidden());
    }

    @Test
    void s017IdempotencyAndDuplicateCheck() throws Exception {
        String key = "s017-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W03"));

        // 首次创建成功
        String firstResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.departmentId").value("201"))
                .andExpect(jsonPath("$.data.weekCode").value("2027-W03"))
                .andExpect(jsonPath("$.data.startDate").value("2027-01-18"))
                .andExpect(jsonPath("$.data.endDate").value("2027-01-24"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.version").value(0))
                .andReturn().getResponse().getContentAsString();
        String weekPlanId = objectMapper.readTree(firstResp).at("/data/weekPlanId").asText();

        // 同键同内容 -> 幂等返回原结果
        mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.weekPlanId").value(weekPlanId));

        // 同键不同内容 -> 409
        String otherBody = objectMapper.writeValueAsString(Map.of("departmentId", 202, "weekCode", "2027-W03"));
        mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(otherBody))
                .andExpect(status().isConflict());

        // 换新键重复创建同科室同周 -> 409 / 44004
        mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "s017-dup-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(44004));
    }

    @Test
    void fullFlowS017S020S022AndSch01() throws Exception {
        // 1. S017 创建内科 2027-W04（2027-01-25 ~ 2027-01-31）周计划
        String planResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "flow-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W04"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long weekPlanId = Long.valueOf(objectMapper.readTree(planResp).at("/data/weekPlanId").asText());

        // 空草稿不能发布 -> 422
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/publish", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", 0))))
                .andExpect(status().isUnprocessableEntity());

        // 2. S020 反例校验：无本科室门诊资格医生（3002 为外科医生） -> 422 / 44008
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3002,
                                "roomId", 401,
                                "shiftPeriodId", 501,
                                "workDate", "2027-01-26",
                                "registrationLevelId", 301))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(44008));

        // 3. S020 正常手排：内科医生 3001、内科一诊室 401、上午班 501（08:00-12:00）、普通号 301（10.00）
        String scheduleResp = mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001,
                                "roomId", 401,
                                "shiftPeriodId", 501,
                                "workDate", "2027-01-26",
                                "registrationLevelId", 301))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.departmentId").value("201"))
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.roomId").value("401"))
                .andExpect(jsonPath("$.data.registrationLevelId").value("301"))
                .andExpect(jsonPath("$.data.registrationFee").value(10.00))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.totalCapacity").value(16))
                .andExpect(jsonPath("$.data.remainingCount").value(16))
                .andReturn().getResponse().getContentAsString();
        JsonNode scheduleData = objectMapper.readTree(scheduleResp).at("/data");
        Long scheduleId = Long.valueOf(scheduleData.get("scheduleId").asText());

        // 同时间重复手排 -> 422 / 44008
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001,
                                "roomId", 401,
                                "shiftPeriodId", 501,
                                "workDate", "2027-01-26",
                                "registrationLevelId", 301))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(44008));

        // 切分出 16 个时段，发布前 SCH-01 返回 available=false
        List<ScheduleSlot> slots = scheduleSlotMapper.selectList(Wrappers.<ScheduleSlot>lambdaQuery()
                .eq(ScheduleSlot::getScheduleId, scheduleId)
                .orderByAsc(ScheduleSlot::getStartTime));
        assertThat(slots).hasSize(16);
        Long firstSlotId = slots.get(0).getId();

        SlotContext draftCtx = scheduleInternalService.getSlotContext(scheduleId, firstSlotId, false);
        assertThat(draftCtx.weekPlanStatus()).isEqualTo(WeekPlanStatus.DRAFT);
        assertThat(draftCtx.scheduleStatus()).isEqualTo(ScheduleStatus.DRAFT);
        assertThat(draftCtx.available()).isFalse();

        // 4. S022 校验旧版本 -> 409
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/publish", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", 0))))
                .andExpect(status().isConflict());

        // 5. S022 发布前如果号别调价，禁止静默改价 -> 422 / 44008
        RegistrationLevel normalLevel = registrationLevelMapper.selectById(301L);
        BigDecimal originalFee = normalLevel.getRegistrationFee();
        normalLevel.setRegistrationFee(new BigDecimal("12.00"));
        registrationLevelMapper.updateById(normalLevel);

        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/publish", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", 1))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(44008))
                .andExpect(jsonPath("$.data.snapshotFee").value(10.00))
                .andExpect(jsonPath("$.data.currentFee").value(12.00));

        // 恢复原价后正常发布（version=1 -> 2）
        normalLevel.setRegistrationFee(originalFee);
        registrationLevelMapper.updateById(normalLevel);

        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/publish", weekPlanId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.scheduleCount").value(1))
                .andExpect(jsonPath("$.data.totalCapacity").value(16))
                .andExpect(jsonPath("$.data.remainingCount").value(16));

        // 6. 发布后调价不影响已发布班次价格快照；SCH-01（含 forUpdate=true）返回可约时段与原价 10.00
        normalLevel.setRegistrationFee(new BigDecimal("15.00"));
        registrationLevelMapper.updateById(normalLevel);

        SlotContext lockedCtx = scheduleInternalService.getSlotContext(scheduleId, firstSlotId, true);
        assertThat(lockedCtx.weekPlanId()).isEqualTo(weekPlanId);
        assertThat(lockedCtx.weekPlanStatus()).isEqualTo(WeekPlanStatus.PUBLISHED);
        assertThat(lockedCtx.scheduleId()).isEqualTo(scheduleId);
        assertThat(lockedCtx.scheduleStatus()).isEqualTo(ScheduleStatus.PUBLISHED);
        assertThat(lockedCtx.slotId()).isEqualTo(firstSlotId);
        assertThat(lockedCtx.slotStatus()).isEqualTo(SlotStatus.OPEN);
        assertThat(lockedCtx.departmentId()).isEqualTo(201L);
        assertThat(lockedCtx.doctorId()).isEqualTo(3001L);
        assertThat(lockedCtx.roomId()).isEqualTo(401L);
        assertThat(lockedCtx.registrationLevelId()).isEqualTo(301L);
        assertThat(lockedCtx.registrationFee()).isEqualByComparingTo("10.00");
        assertThat(lockedCtx.capacity()).isEqualTo(1);
        assertThat(lockedCtx.remainingCount()).isEqualTo(1);
        assertThat(lockedCtx.available()).isTrue();

        // SCH-01 归属校验：时段不属于指定排班 -> 422
        assertThatThrownBy(() -> scheduleInternalService.getSlotContext(4101L, firstSlotId, false))
                .isInstanceOf(ScheduleException.class)
                .extracting("httpStatus")
                .isEqualTo(422);

        // 号别停用后不能再用于新排班（检验一下）
        normalLevel.setStatus(EnableStatus.DISABLED);
        registrationLevelMapper.updateById(normalLevel);
        String plan2Resp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "flow-disabled-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W05"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long weekPlan2Id = Long.valueOf(objectMapper.readTree(plan2Resp).at("/data/weekPlanId").asText());
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", weekPlan2Id)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001,
                                "roomId", 401,
                                "shiftPeriodId", 501,
                                "workDate", "2027-02-02",
                                "registrationLevelId", 301))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(44008));
    }
}

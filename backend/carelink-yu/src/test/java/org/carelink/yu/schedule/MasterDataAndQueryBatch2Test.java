package org.carelink.yu.schedule;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Batch 2 集成测试：LEVEL-02～05、S001～S008、S015/S016/S018、S024～S028。
 */
class MasterDataAndQueryBatch2Test extends AbstractDbIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void level02To05CrudAndStatusLifecycle() throws Exception {
        // LEVEL-03 新增
        String created = mockMvc.perform(post("/api/v1/registration-levels")
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "levelCode", "VIP_TEST",
                                "registrationLevelName", "测试特诊号",
                                "registrationFee", 88.50,
                                "sortOrder", 50))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.levelCode").value("VIP_TEST"))
                .andExpect(jsonPath("$.data.status").value("ENABLED"))
                .andReturn().getResponse().getContentAsString();
        String id = objectMapper.readTree(created).at("/data/registrationLevelId").asText();

        // LEVEL-02 详情
        mockMvc.perform(get("/api/v1/registration-levels/{id}", id).with(asRole(1002L, "PATIENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registrationLevelName").value("测试特诊号"));

        // LEVEL-04 更新
        mockMvc.perform(put("/api/v1/registration-levels/{id}", id)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "levelCode", "VIP_TEST",
                                "registrationLevelName", "测试特诊号改",
                                "registrationFee", 99.00,
                                "sortOrder", 51))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registrationFee").value(99.00));

        // LEVEL-05 停用后患者查详情返回 404
        mockMvc.perform(patch("/api/v1/registration-levels/{id}/status", id)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "DISABLED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));

        mockMvc.perform(get("/api/v1/registration-levels/{id}", id).with(asRole(1002L, "PATIENT")))
                .andExpect(status().isNotFound());
    }

    @Test
    void roomAndShiftCrudEndpoints() throws Exception {
        // S001～S004 诊室
        String roomResp = mockMvc.perform(post("/api/v1/scheduling/clinic-rooms")
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "departmentId", 201,
                                "code", "M199",
                                "name", "内科临时诊室"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("M199"))
                .andReturn().getResponse().getContentAsString();
        String roomId = objectMapper.readTree(roomResp).at("/data/roomId").asText();

        mockMvc.perform(get("/api/v1/scheduling/clinic-rooms").param("departmentId", "201").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(put("/api/v1/scheduling/clinic-rooms/{id}", roomId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "departmentId", 201,
                                "code", "M199",
                                "name", "内科临时诊室更新"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("内科临时诊室更新"));

        mockMvc.perform(patch("/api/v1/scheduling/clinic-rooms/{id}/status", roomId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "DISABLED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));

        // S005～S008 班次模板
        String shiftResp = mockMvc.perform(post("/api/v1/scheduling/shift-periods")
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "NIGHT_T",
                                "name", "夜班测试",
                                "startTime", "18:00:00",
                                "endTime", "21:00:00",
                                "crossDay", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("NIGHT_T"))
                .andReturn().getResponse().getContentAsString();
        String shiftId = objectMapper.readTree(shiftResp).at("/data/shiftPeriodId").asText();

        mockMvc.perform(get("/api/v1/scheduling/shift-periods").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(put("/api/v1/scheduling/shift-periods/{id}", shiftId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "NIGHT_T",
                                "name", "晚班测试",
                                "startTime", "18:00:00",
                                "endTime", "22:00:00",
                                "crossDay", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("晚班测试"));

        mockMvc.perform(patch("/api/v1/scheduling/shift-periods/{id}/status", shiftId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "DISABLED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
    }

    @Test
    void weekPlanAndScheduleQueryDraftAndDoctorSelfScope() throws Exception {
        // S017 建周计划 + S015/S016 查询
        String planResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "b2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W06"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String planId = objectMapper.readTree(planResp).at("/data/weekPlanId").asText();

        mockMvc.perform(get("/api/v1/scheduling/week-plans").param("weekCode", "2027-W06").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        mockMvc.perform(get("/api/v1/scheduling/week-plans/{id}", planId).with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.weekCode").value("2027-W06"));

        // S020 新增排班
        String schedResp = mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", planId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001,
                                "roomId", 401,
                                "shiftPeriodId", 501,
                                "workDate", "2027-02-09",
                                "registrationLevelId", 301))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String schedId = objectMapper.readTree(schedResp).at("/data/scheduleId").asText();

        // S024 / S025 / S028：医生 1003(3001) 可查本人，医生 1004(3002) 不可查 3001
        mockMvc.perform(get("/api/v1/scheduling/schedules").param("weekPlanId", planId).with(asDoctor(1003L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        mockMvc.perform(get("/api/v1/scheduling/schedules/{id}", schedId).with(asDoctor(1004L)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/scheduling/schedules/{id}/slots", schedId).with(asDoctor(1003L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(16));

        // S026 修改草稿排班并重建时段（改下午班 502: 14:00-17:00，每 30 分钟 -> 6 个时段）
        mockMvc.perform(put("/api/v1/scheduling/schedules/{id}", schedId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001,
                                "roomId", 401,
                                "shiftPeriodId", 502,
                                "workDate", "2027-02-09",
                                "registrationLevelId", 302,
                                "slotDurationMinutes", 30,
                                "capacityPerSlot", 2,
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCapacity").value(12))
                .andExpect(jsonPath("$.data.registrationFee").value(30.00));

        // S027 删除草稿排班 + S018 删除草稿周计划
        mockMvc.perform(delete("/api/v1/scheduling/schedules/{id}", schedId).with(asAdmin()))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/scheduling/week-plans/{id}", planId).with(asAdmin()))
                .andExpect(status().isOk());
    }
}

package org.carelink.yu.schedule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.yu.ai.DeepSeekClient;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Batch 3～5 集成测试：
 * - Batch 3：S029 时段停约/恢复、S039 单班停诊、S023 整周下架；
 * - Batch 4：S009～S014 规则与 AI 解析、S021 智能生成、S031 任务查询；
 * - Batch 5：S032 模板下载、S033 上传、S035 查详情、S037 预览、S038 提交。
 */
class OpsRuleGenerateImportBatch3To5Test extends AbstractDbIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private DeepSeekClient deepSeek;

    @Test
    void batch3OpsSlotStopSuspendAndWeekCancel() throws Exception {
        // 创建并发布 2027-W07（2027-02-15 ~ 2027-02-21）周计划，含 2 个班次
        String planResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "b3-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W07"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String planId = objectMapper.readTree(planResp).at("/data/weekPlanId").asText();

        String s1Resp = mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", planId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001, "roomId", 401, "shiftPeriodId", 501,
                                "workDate", "2027-02-16", "registrationLevelId", 301))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String s1Id = objectMapper.readTree(s1Resp).at("/data/scheduleId").asText();

        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/schedules", planId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "doctorId", 3001, "roomId", 401, "shiftPeriodId", 502,
                                "workDate", "2027-02-16", "registrationLevelId", 301))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/publish", planId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        // S028 取第一个时段 -> S029 停约 -> 恢复
        String slotsResp = mockMvc.perform(get("/api/v1/scheduling/schedules/{id}/slots", s1Id).with(asAdmin()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String slotId = objectMapper.readTree(slotsResp).at("/data/0/slotId").asText();

        mockMvc.perform(patch("/api/v1/scheduling/schedule-slots/{id}/status", slotId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "STOPPED", "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("STOPPED"))
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(patch("/api/v1/scheduling/schedule-slots/{id}/status", slotId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "OPEN", "version", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        // S039 单班停诊（s1 发布后 version=1）
        mockMvc.perform(post("/api/v1/scheduling/schedules/{id}/suspend", s1Id)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "医生临时学术会议", "version", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduleId").value(s1Id));

        // S023 整周下架（plan 发布后 version=3）
        mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/cancel", planId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "科室整体调整", "version", 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
    }

    @Test
    void batch4RulesAiParseAndSmartGeneration() throws Exception {
        // 仅模拟模型返回，仍经过公共 AI 结构校验、排班代号反查和智能生成。
        when(deepSeek.model()).thenReturn("schedule-test");
        when(deepSeek.structured(anyString(), any(JsonNode.class))).thenReturn(objectMapper.readTree("""
                {
                  "schemaVersion": "1",
                  "requirements": [
                    {"date":"2027-02-22","shiftPeriodId":"B1","doctorCount":1,"roomIds":["R1"],"eligibleDoctorIds":["D1"]},
                    {"date":"2027-02-23","shiftPeriodId":"B1","doctorCount":1,"roomIds":["R1"],"eligibleDoctorIds":["D1"]}
                  ],
                  "fixedAssignments": [],
                  "doctorConstraints": [],
                  "generationDefaults": {"maxShiftsPerWeek":5}
                }
                """));
        // S011 新增规则 -> S009/S010 查询 -> S012 修改原文 -> S014 AI 解析
        String ruleResp = mockMvc.perform(post("/api/v1/scheduling/rules")
                        .with(asAdmin())
                        .header("Idempotency-Key", "r-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "内科 2027-W08 规则",
                                "departmentId", 201,
                                "weekCode", "2027-W08",
                                "contentText", "演示内科医生于周一上午在内科一诊室出诊，每人本周最多 5 班。"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String ruleId = objectMapper.readTree(ruleResp).at("/data/ruleId").asText();

        mockMvc.perform(get("/api/v1/scheduling/rules").param("weekCode", "2027-W08").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        mockMvc.perform(put("/api/v1/scheduling/rules/{id}", ruleId)
                        .with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "内科 2027-W08 规则",
                                "contentText", "演示内科医生于周一和周二上午在内科一诊室出诊，每人本周最多 5 班。",
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(post("/api/v1/scheduling/rules/{id}/parse", ruleId)
                        .with(asAdmin())
                        .header("Idempotency-Key", "parse-" + UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.data.parsedRule.requirements.length()").value(2))
                .andExpect(jsonPath("$.data.parsedRule.generationDefaults.maxShiftsPerWeek").value(5));

        // S017 建周计划 -> S021 智能生成 -> S031 查任务
        String planResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "gen-plan-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W08"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String planId = objectMapper.readTree(planResp).at("/data/weekPlanId").asText();

        String genResp = mockMvc.perform(post("/api/v1/scheduling/week-plans/{id}/generate", planId)
                        .with(asAdmin())
                        .header("Idempotency-Key", "gen-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruleId", Long.valueOf(ruleId),
                                "registrationLevelId", 301,
                                "version", 0))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(202))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andReturn().getResponse().getContentAsString();
        String taskId = objectMapper.readTree(genResp).at("/data/taskId").asText();

        mockMvc.perform(get("/api/v1/scheduling/tasks/{id}", taskId).with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.resultSummary.scheduleCount").value(2));
    }

    @Test
    void batch5ImportTemplateUploadPreviewAndCommit() throws Exception {
        // S032 模板下载
        byte[] tpl = mockMvc.perform(get("/api/v1/scheduling/imports/template").with(asAdmin()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(tpl.length).isGreaterThan(100);

        // S017 建 2027-W09（2027-03-01 ~ 2027-03-07）周计划
        String planResp = mockMvc.perform(post("/api/v1/scheduling/week-plans")
                        .with(asAdmin())
                        .header("Idempotency-Key", "imp-plan-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("departmentId", 201, "weekCode", "2027-W09"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String planId = objectMapper.readTree(planResp).at("/data/weekPlanId").asText();

        // S033 上传 UTF-8 CSV -> S035 查详情 -> S037 预览校验 -> S038 提交导入
        String csvContent = "医生工号,出诊日期,班次编码,诊室编码,号别编码,时段时长,每时段容量,备注\n"
                + "DEMO-D001,2027-03-02,AM,M101,NORMAL,15,1,CSV导入测试\n"
                + "DEMO-D001,2027-03-03,PM,M101,EXPERT,30,2,专家号测试\n";
        MockMultipartFile file = new MockMultipartFile(
                "file", "schedule.csv", "text/csv", csvContent.getBytes(StandardCharsets.UTF_8));

        String uploadResp = mockMvc.perform(multipart("/api/v1/scheduling/imports")
                        .file(file)
                        .param("weekPlanId", planId)
                        .header("Idempotency-Key", "imp-up-" + UUID.randomUUID())
                        .with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UPLOADED"))
                .andReturn().getResponse().getContentAsString();
        JsonNode uploadData = objectMapper.readTree(uploadResp).at("/data");
        String importId = uploadData.get("importId").asText();
        assertThat(uploadData.has("fileUrl")).isFalse();

        mockMvc.perform(get("/api/v1/scheduling/imports/{id}", importId).with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileName").value("schedule.csv"));

        mockMvc.perform(post("/api/v1/scheduling/imports/{id}/preview", importId).with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("VALID"))
                .andExpect(jsonPath("$.data.totalRows").value(2))
                .andExpect(jsonPath("$.data.successRows").value(2))
                .andExpect(jsonPath("$.data.failedRows").value(0));

        mockMvc.perform(post("/api/v1/scheduling/imports/{id}/commit", importId)
                        .header("Idempotency-Key", "imp-commit-" + UUID.randomUUID())
                        .with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceType").value("IMPORT"))
                .andExpect(jsonPath("$.data.scheduleCount").value(2))
                .andExpect(jsonPath("$.data.totalCapacity").value(28));
    }
}

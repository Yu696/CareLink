package org.carelink.yu.medicalstaff;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 科室 / 医生 / 护士在真实 MySQL 个人库（127.0.0.1:13307，dev.py --demo）上的集成测试。
 * 依赖演示数据：科室 201~206、医生 3001~3004、护士 3201、账号 1001~1007；测试事务结束回滚。
 */
class MedicalStaffMysqlIntegrationTest extends AbstractDbIntegrationTest {
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    private static RequestPostProcessor patient() { return asRole(1002, "PATIENT"); }

    @Test
    void departmentsReadWriteAgainstMysqlJsonColumn() throws Exception {
        // 患者读启用科室，keywords 从 MySQL JSON 列映射为数组
        mockMvc.perform(get("/api/v1/departments").with(patient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(6)))
                .andExpect(jsonPath("$.data[0].departmentId").value("201"))
                .andExpect(jsonPath("$.data[0].departmentName").value("普通内科"))
                .andExpect(jsonPath("$.data[0].keywords", contains("内科")));
        mockMvc.perform(get("/api/v1/departments").param("keyword", "儿科").with(patient()))
                .andExpect(jsonPath("$.data[*].departmentId", contains("203")));
        mockMvc.perform(get("/api/v1/departments/204").with(patient()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.departmentName").value("检验科"));

        // 非管理员不能写
        mockMvc.perform(post("/api/v1/departments").with(patient()).contentType("application/json")
                        .content("{\"departmentCode\":\"UROLOGY\",\"departmentName\":\"泌尿外科\"}"))
                .andExpect(status().isForbidden());

        // 管理员新增：JSON 数组写入 MySQL JSON 列
        var created = mockMvc.perform(post("/api/v1/departments").with(asAdmin()).contentType("application/json")
                        .content("""
                                {"departmentCode":"UROLOGY","departmentName":"泌尿外科","description":"泌尿系统疾病",
                                 "serviceScope":"泌尿外科门诊","keywords":["泌尿","结石"],"sortOrder":70}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.departmentId").isString())
                .andExpect(jsonPath("$.data.keywords", contains("泌尿", "结石")))
                .andExpect(jsonPath("$.data.status").value("ENABLED"))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).at("/data/departmentId").asText();
        String stored = db.queryForObject("SELECT keywords FROM department WHERE id = ?", String.class, Long.valueOf(id));
        assertTrue(stored != null && stored.contains("泌尿") && stored.contains("结石"));
        mockMvc.perform(get("/api/v1/departments").with(patient()))
                .andExpect(jsonPath("$.data", hasSize(7)))
                .andExpect(jsonPath("$.data[*].departmentId", hasItem(id)));

        // 整单更新：清空描述、替换关键词
        mockMvc.perform(put("/api/v1/departments/" + id).with(asAdmin()).contentType("application/json")
                        .content("""
                                {"departmentCode":"UROLOGY","departmentName":"泌尿外科门诊","keywords":["肾脏"],"sortOrder":71}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departmentName").value("泌尿外科门诊"))
                .andExpect(jsonPath("$.data.keywords", contains("肾脏")))
                .andExpect(jsonPath("$.data.description").doesNotExist())
                .andExpect(jsonPath("$.data.serviceScope").doesNotExist());
        mockMvc.perform(put("/api/v1/departments/" + id).with(asAdmin()).contentType("application/json")
                        .content("{\"departmentCode\":\"UROLOGY\",\"departmentName\":\"泌尿外科门诊\",\"parentId\":\"" + id + "\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        mockMvc.perform(post("/api/v1/departments").with(asAdmin()).contentType("application/json")
                        .content("{\"departmentCode\":\"UROLOGY\",\"departmentName\":\"重复编码\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));

        // 停用后患者不可见
        mockMvc.perform(patch("/api/v1/departments/" + id + "/status").with(asAdmin()).contentType("application/json")
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"));
        mockMvc.perform(get("/api/v1/departments/" + id).with(patient()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        mockMvc.perform(get("/api/v1/departments/" + id).with(asAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"));
    }

    @Test
    void doctorsAndNursesReadWriteAgainstMysql() throws Exception {
        // 患者只看到具备门诊资格的医生与匹配科室
        mockMvc.perform(get("/api/v1/doctors").with(patient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")))
                .andExpect(jsonPath("$.data.items[0].departments[*].departmentId", contains("201")))
                .andExpect(jsonPath("$.data.items[0].userId").doesNotExist());
        mockMvc.perform(get("/api/v1/doctors").param("roleCode", "EXAM_DOCTOR").with(asAdmin()))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3003")));
        mockMvc.perform(get("/api/v1/doctors").param("outpatientOnly", "true").with(asAdmin()))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")));

        // 医生本人
        mockMvc.perform(get("/api/v1/doctors/me").with(asRole(1003, "DOCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.doctorName").value("演示内科医生"))
                .andExpect(jsonPath("$.data.employeeNo").value("DEMO-D001"))
                .andExpect(jsonPath("$.data.specialtyTags", contains("内科")))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("201", "204")))
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(true))
                .andExpect(jsonPath("$.data.departments[1].outpatientEnabled").value(false));

        // 管理员更新资料：specialtyTags JSON 列回写
        mockMvc.perform(put("/api/v1/doctors/3001").with(asAdmin()).contentType("application/json")
                        .content("""
                                {"employeeNo":"DEMO-D001","gender":"FEMALE","title":"副主任医师","specialty":"心内科",
                                 "specialtyTags":["内科","呼吸"],"introduction":"简介"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("副主任医师"))
                .andExpect(jsonPath("$.data.specialtyTags", contains("内科", "呼吸")))
                .andExpect(jsonPath("$.data.employeeNo").value("DEMO-D001"));
        // 整体更新执业关系与门诊开关
        mockMvc.perform(put("/api/v1/doctors/3001/departments").with(asAdmin()).contentType("application/json")
                        .content("{\"departmentIds\":[\"201\",\"202\"],\"primaryDepartmentId\":\"202\",\"outpatientDepartmentIds\":[\"202\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("202", "201")))
                .andExpect(jsonPath("$.data.departments[0].isPrimary").value(true))
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(true))
                .andExpect(jsonPath("$.data.departments[1].outpatientEnabled").value(false));
        mockMvc.perform(get("/api/v1/doctors/3001").with(patient()))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("202")));

        // 医生状态：停用后患者不可见
        mockMvc.perform(patch("/api/v1/doctors/3002/status").with(asAdmin()).contentType("application/json")
                        .content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("INACTIVE"));
        mockMvc.perform(get("/api/v1/doctors").with(patient()))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001")));

        // 护士：管理员列表、护士长限本科室、本人详情
        mockMvc.perform(get("/api/v1/nurses").with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].nurseId").value("3201"))
                .andExpect(jsonPath("$.data.items[0].nurseName").value("演示护士"))
                .andExpect(jsonPath("$.data.items[0].departmentName").value("普通内科"));
        mockMvc.perform(get("/api/v1/nurses").with(asRole(1007, "NURSE")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));
        mockMvc.perform(get("/api/v1/nurses").with(asRole(1007, "NURSE", "HEAD_NURSE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[*].nurseId", contains("3201")));
        mockMvc.perform(get("/api/v1/nurses/3201").with(asRole(1007, "NURSE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nurseId").value("3201"));
        mockMvc.perform(get("/api/v1/nurses/3201").with(patient()))
                .andExpect(status().isForbidden());

        // 管理员更新护士档案与状态
        mockMvc.perform(put("/api/v1/nurses/3201").with(asAdmin()).contentType("application/json")
                        .content("""
                                {"employeeNo":"DEMO-N001","departmentId":"202","gender":"FEMALE","nurseType":"INPATIENT","title":"护师"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("1007"))
                .andExpect(jsonPath("$.data.departmentName").value("普通外科"))
                .andExpect(jsonPath("$.data.nurseType").value("INPATIENT"))
                .andExpect(jsonPath("$.data.title").value("护师"));
        mockMvc.perform(patch("/api/v1/nurses/3201/status").with(asAdmin()).contentType("application/json")
                        .content("{\"status\":\"LEFT\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("LEFT"));
        String nurseStatus = db.queryForObject("SELECT status FROM nurse WHERE id = 3201", String.class);
        assertNotNull(nurseStatus);
        org.junit.jupiter.api.Assertions.assertEquals("LEFT", nurseStatus);
        org.junit.jupiter.api.Assertions.assertTrue(storedTagContains("内科"));
    }

    private boolean storedTagContains(String tag) {
        String tags = db.queryForObject("SELECT specialty_tags FROM doctor WHERE id = 3001", String.class);
        return tags != null && tags.contains(tag);
    }
}

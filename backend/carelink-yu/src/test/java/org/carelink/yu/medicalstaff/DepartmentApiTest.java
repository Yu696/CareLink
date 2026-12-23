package org.carelink.yu.medicalstaff;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class DepartmentApiTest {
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired DepartmentService departments;

    static final String secret = UUID.randomUUID().toString();
    static final String password = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url",
                () -> "jdbc:h2:mem:carelink_mstaff;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        props.add("spring.sql.init.schema-locations",
                () -> "classpath:demo-schema.sql,classpath:medicalstaff-test-schema.sql");
        props.add("carelink.service-token", () -> secret);
        props.add("carelink.demo-password", () -> password);
    }

    String login(String name) throws Exception {
        var result = web.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(java.util.Map.of("username", name, "password", password))))
                .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).at("/data/token").asText();
    }

    @BeforeEach
    void seed() {
        db.update("DELETE FROM department");
        insert(201, "INTERNAL", "内科", null, "心内、呼吸等", "[\"发热\",\"咳嗽\"]", 1, "ENABLED", 0);
        insert(202, "SURGERY", "外科", null, "普外、骨科", "[]", 2, "ENABLED", 0);
        insert(203, "INTERNAL_OUT", "内科门诊", 201L, null, "[]", 3, "ENABLED", 0);
        insert(204, "LAB", "检验科", null, "临床检验", "[]", 4, "DISABLED", 0);
        insert(205, "OLD", "已删除科室", null, null, "[]", 5, "ENABLED", 1);
    }

    void insert(long id, String code, String name, Long parentId, String scope, String keywords, int sortOrder,
                String status, int deleted) {
        db.update("""
                INSERT INTO department (id, department_code, department_name, parent_id, description, service_scope,
                                        keywords, location, phone, sort_order, status, deleted)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, code, name, parentId, null, scope, keywords, null, null, sortOrder, status, deleted);
    }

    @Test
    void patientOnlySeesEnabledDepartments() throws Exception {
        String token = login("demo_patient");
        web.perform(get("/api/v1/departments")).andExpect(status().isUnauthorized());

        web.perform(get("/api/v1/departments").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[*].departmentId", contains("201", "202", "203")))
                .andExpect(jsonPath("$.data[0].departmentName").value("内科"))
                .andExpect(jsonPath("$.data[0].keywords", contains("发热", "咳嗽")))
                .andExpect(jsonPath("$.data[0].status").value("ENABLED"))
                .andExpect(jsonPath("$.data[2].parentId").value("201"));

        web.perform(get("/api/v1/departments").param("status", "DISABLED").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(0)));
        web.perform(get("/api/v1/departments").param("keyword", "内科").header("Authorization", token))
                .andExpect(jsonPath("$.data[*].departmentId", contains("201", "203")));
        web.perform(get("/api/v1/departments").param("parentId", "201").header("Authorization", token))
                .andExpect(jsonPath("$.data[*].departmentId", contains("203")));
        web.perform(get("/api/v1/departments").param("status", "BROKEN").header("Authorization", token))
                .andExpect(status().isBadRequest());

        web.perform(get("/api/v1/departments/201").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.serviceScope").value("心内、呼吸等"));
        web.perform(get("/api/v1/departments/204").header("Authorization", token))
                .andExpect(status().isNotFound());
        web.perform(get("/api/v1/departments/205").header("Authorization", token))
                .andExpect(status().isNotFound());
        web.perform(get("/api/v1/departments/999").header("Authorization", token))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCanSeeDisabledAndFilterByStatus() throws Exception {
        String token = login("demo_admin");
        web.perform(get("/api/v1/departments").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].departmentId", contains("201", "202", "203", "204")));
        web.perform(get("/api/v1/departments").param("status", "DISABLED").header("Authorization", token))
                .andExpect(jsonPath("$.data[*].departmentId", contains("204")));
        web.perform(get("/api/v1/departments/204").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"))
                .andExpect(jsonPath("$.data.keywords", hasSize(0)));
        web.perform(get("/api/v1/departments/205").header("Authorization", token))
                .andExpect(status().isNotFound());
    }

    @Test
    void internalEndpointsRequireServiceToken() throws Exception {
        String token = login("demo_patient");
        web.perform(get("/internal/v1/departments"))
                .andExpect(status().isForbidden());
        web.perform(get("/internal/v1/departments").header("Authorization", token))
                .andExpect(status().isForbidden());

        web.perform(get("/internal/v1/departments").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(3)))
                .andExpect(jsonPath("$.data.items[*].departmentId", contains("201", "202", "203")))
                .andExpect(jsonPath("$.data.items[0].departmentCode").value("INTERNAL"))
                .andExpect(jsonPath("$.data.items[0].departmentName").value("内科"))
                .andExpect(jsonPath("$.data.items[0].status").value("ENABLED"))
                .andExpect(jsonPath("$.data.items[0].serviceScope").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].keywords").doesNotExist());
        web.perform(get("/internal/v1/departments").param("keyword", "内科").header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.items[*].departmentId", contains("201", "203")));
        web.perform(get("/internal/v1/departments").param("enabled", "false").header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.items[*].departmentId", contains("204")));

        web.perform(get("/internal/v1/departments/204").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departmentId").value("204"))
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
        web.perform(get("/internal/v1/departments/999").header("X-Service-Token", secret))
                .andExpect(status().isNotFound());
        web.perform(get("/internal/v1/departments/999"))
                .andExpect(status().isForbidden());
    }

    @Test
    void base04ListEnabledExposesScopeAndKeywords() {
        var enabled = departments.listEnabled();
        org.junit.jupiter.api.Assertions.assertEquals(3, enabled.size());
        org.junit.jupiter.api.Assertions.assertEquals("201", enabled.get(0).departmentId().toString());
        org.junit.jupiter.api.Assertions.assertEquals("心内、呼吸等", enabled.get(0).serviceScope());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("发热", "咳嗽"), enabled.get(0).keywords());
    }

    static final String CREATE_BODY = """
            {"departmentCode":"PEDIATRICS","departmentName":"儿科","parentId":"201",
             "description":"儿童常见病","serviceScope":"14 岁以下儿童诊疗",
             "keywords":["儿童","发热"],"location":"门诊楼2层","phone":"024-12345678","sortOrder":5}
            """;

    @Test
    void adminCreatesAndUpdatesDepartment() throws Exception {
        String patient = login("demo_patient");
        String admin = login("demo_admin");

        web.perform(post("/api/v1/departments").header("Authorization", patient)
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isForbidden());
        web.perform(post("/api/v1/departments").contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());

        var created = web.perform(post("/api/v1/departments").header("Authorization", admin)
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.departmentId").isString())
                .andExpect(jsonPath("$.data.departmentCode").value("PEDIATRICS"))
                .andExpect(jsonPath("$.data.parentId").value("201"))
                .andExpect(jsonPath("$.data.keywords", contains("儿童", "发热")))
                .andExpect(jsonPath("$.data.sortOrder").value(5))
                .andExpect(jsonPath("$.data.status").value("ENABLED"))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).at("/data/departmentId").asText();

        web.perform(get("/api/v1/departments").param("keyword", "儿科").header("Authorization", patient))
                .andExpect(jsonPath("$.data[*].departmentId", contains(id)));

        // 编码重复、必填缺失、上级不存在
        web.perform(post("/api/v1/departments").header("Authorization", admin)
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(post("/api/v1/departments").header("Authorization", admin)
                        .contentType("application/json").content("{\"departmentCode\":\" \",\"departmentName\":\"儿科\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post("/api/v1/departments").header("Authorization", admin)
                        .contentType("application/json").content("{\"departmentCode\":\"X1\",\"departmentName\":\"X1\",\"parentId\":\"999\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));

        // 整单更新：清空可选字段、修改关键词
        String updateBody = """
                {"departmentCode":"PEDIATRICS","departmentName":"儿科门诊","parentId":"201",
                 "keywords":[],"location":"门诊楼3层","sortOrder":6}
                """;
        web.perform(put("/api/v1/departments/" + id).header("Authorization", admin)
                        .contentType("application/json").content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departmentName").value("儿科门诊"))
                .andExpect(jsonPath("$.data.keywords", hasSize(0)))
                .andExpect(jsonPath("$.data.description").doesNotExist())
                .andExpect(jsonPath("$.data.serviceScope").doesNotExist())
                .andExpect(jsonPath("$.data.phone").doesNotExist())
                .andExpect(jsonPath("$.data.location").value("门诊楼3层"))
                .andExpect(jsonPath("$.data.status").value("ENABLED"));

        web.perform(put("/api/v1/departments/" + id).header("Authorization", patient)
                        .contentType("application/json").content(updateBody))
                .andExpect(status().isForbidden());
        web.perform(put("/api/v1/departments/999").header("Authorization", admin)
                        .contentType("application/json").content(updateBody))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        // 编码与别科重复
        web.perform(put("/api/v1/departments/" + id).header("Authorization", admin)
                        .contentType("application/json").content(updateBody.replace("PEDIATRICS", "INTERNAL")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        // 自己当上级、子科室当上级（201 → 203 → 201 成环）
        web.perform(put("/api/v1/departments/201").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentCode\":\"INTERNAL\",\"departmentName\":\"内科\",\"parentId\":\"203\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(put("/api/v1/departments/203").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentCode\":\"INTERNAL_OUT\",\"departmentName\":\"内科门诊\",\"parentId\":\"203\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
    }

    @Test
    void adminChangesDepartmentStatus() throws Exception {
        String patient = login("demo_patient");
        String admin = login("demo_admin");
        String body = "{\"status\":\"ENABLED\"}";

        web.perform(patch("/api/v1/departments/204/status").header("Authorization", patient)
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        web.perform(patch("/api/v1/departments/204/status").header("Authorization", admin)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departmentId").value("204"))
                .andExpect(jsonPath("$.data.status").value("ENABLED"));
        web.perform(get("/api/v1/departments/204").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ENABLED"));

        web.perform(patch("/api/v1/departments/201/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"));
        web.perform(get("/api/v1/departments/201").header("Authorization", patient))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(get("/api/v1/departments").header("Authorization", patient))
                .andExpect(jsonPath("$.data[*].departmentId", contains("202", "203", "204")));

        web.perform(patch("/api/v1/departments/204/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"BROKEN\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(patch("/api/v1/departments/999/status").header("Authorization", admin)
                        .contentType("application/json").content(body))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
    }
}

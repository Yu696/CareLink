package org.carelink.yu.medicalstaff;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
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
class NurseApiTest {
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    static final String secret = UUID.randomUUID().toString();
    static final String password = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url",
                () -> "jdbc:h2:mem:carelink_mstaff_nurse;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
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

    String passwordHash;

    @BeforeEach
    void seed() {
        db.update("DELETE FROM nurse");
        db.update("DELETE FROM department");
        db.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 9010 AND 9015");
        db.update("DELETE FROM sys_user WHERE id BETWEEN 9010 AND 9015");
        passwordHash = db.queryForObject("SELECT password FROM sys_user WHERE id=1007", String.class);
        db.update("UPDATE sys_user SET real_name='陈护士', status='ENABLED' WHERE id=1007");
        db.update("UPDATE sys_user SET real_name='护士长甲' WHERE id=9010");

        insertUser(9010, "test_9010", "护士长甲", "ENABLED", 105, 110);
        insertUser(9011, "test_9011", "护士乙", "ENABLED", 105);
        insertUser(9012, "test_9012", "护士丙", "ENABLED", 105);
        insertUser(9013, "test_9013", "测试护士13", "ENABLED", 105);
        insertUser(9014, "test_9014", "测试护士14", "ENABLED", 105);
        insertUser(9015, "test_9015", "停用护士", "DISABLED", 105);

        insertDept(201, "INTERNAL", "内科", 1, "ENABLED");
        insertDept(202, "SURGERY", "外科", 2, "ENABLED");
        insertDept(204, "LAB", "检验科", 4, "DISABLED");

        insertNurse(3201, 9010, "N001", 201, "BOTH", "FEMALE", "护士长", "ACTIVE");
        insertNurse(3202, 1007, "N002", 201, "OUTPATIENT", "FEMALE", "护师", "ACTIVE");
        insertNurse(3203, 9011, "N003", 202, "INPATIENT", "MALE", null, "INACTIVE");
        insertNurse(3204, 9012, "N004", 201, "INPATIENT", "UNKNOWN", "主管护师", "ACTIVE");
    }

    void insertUser(long id, String username, String realName, String status, long... roleIds) {
        db.update("INSERT INTO sys_user (id, username, password, real_name, status, deleted) VALUES (?,?,?,?,?,0)",
                id, username, passwordHash, realName, status);
        long linkId = id * 10;
        for (long roleId : roleIds) {
            db.update("INSERT INTO sys_user_role(id, user_id, role_id) VALUES (?,?,?)", linkId++, id, roleId);
        }
    }

    void insertDept(long id, String code, String name, int sort, String status) {
        db.update("INSERT INTO department (id, department_code, department_name, keywords, sort_order, status, deleted) VALUES (?,?,?,'[]',?,?,0)",
                id, code, name, sort, status);
    }

    void insertNurse(long id, long userId, String employeeNo, long departmentId, String nurseType, String gender,
                     String title, String status) {
        db.update("""
                INSERT INTO nurse (id, user_id, employee_no, department_id, nurse_type, gender, title, status, deleted)
                VALUES (?,?,?,?,?,?,?,?,0)
                """, id, userId, employeeNo, departmentId, nurseType, gender, title, status);
    }

    @Test
    void listingRespectsHeadNurseScopeAndFilters() throws Exception {
        web.perform(get("/api/v1/nurses")).andExpect(status().isUnauthorized());
        String admin = login("demo_admin");
        String patient = login("demo_patient");
        String plainNurse = login("demo_nurse");
        String headNurse = login("test_9010");

        web.perform(get("/api/v1/nurses").header("Authorization", patient))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));
        web.perform(get("/api/v1/nurses").header("Authorization", plainNurse))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));

        web.perform(get("/api/v1/nurses").header("Authorization", headNurse))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3202", "3204")))
                .andExpect(jsonPath("$.data.total").value(3));
        web.perform(get("/api/v1/nurses").param("departmentId", "202").header("Authorization", headNurse))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.total").value(0));

        web.perform(get("/api/v1/nurses").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3202", "3203", "3204")))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.items[0].userId").value("9010"))
                .andExpect(jsonPath("$.data.items[0].nurseName").value("护士长甲"))
                .andExpect(jsonPath("$.data.items[0].departmentId").value("201"))
                .andExpect(jsonPath("$.data.items[0].departmentName").value("内科"))
                .andExpect(jsonPath("$.data.items[0].gender").value("FEMALE"))
                .andExpect(jsonPath("$.data.items[0].nurseType").value("BOTH"))
                .andExpect(jsonPath("$.data.items[0].title").value("护士长"))
                .andExpect(jsonPath("$.data.items[2].title").doesNotExist());
        web.perform(get("/api/v1/nurses").param("nurseType", "INPATIENT").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3203", "3204")));
        web.perform(get("/api/v1/nurses").param("nurseType", "OUTPATIENT").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3202")));
        web.perform(get("/api/v1/nurses").param("nurseType", "BOTH").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201")));
        web.perform(get("/api/v1/nurses").param("status", "ACTIVE").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3202", "3204")));
        web.perform(get("/api/v1/nurses").param("status", "INACTIVE").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3203")));
        web.perform(get("/api/v1/nurses").param("departmentId", "202").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3203")));
        web.perform(get("/api/v1/nurses").param("keyword", "护师").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3202", "3204")));
        web.perform(get("/api/v1/nurses").param("keyword", "陈").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3202")));
        web.perform(get("/api/v1/nurses").param("page", "2").param("size", "2").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3203", "3204")))
                .andExpect(jsonPath("$.data.total").value(4));

        web.perform(get("/api/v1/nurses").param("nurseType", "BAD").header("Authorization", admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/api/v1/nurses").param("status", "BAD").header("Authorization", admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/api/v1/nurses").param("size", "101").header("Authorization", admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
    }

    @Test
    void detailPermissionsForSelfHeadNurseAndAdmin() throws Exception {
        String admin = login("demo_admin");
        String patient = login("demo_patient");
        String self = login("demo_nurse");
        String headNurse = login("test_9010");

        web.perform(get("/api/v1/nurses/3202")).andExpect(status().isUnauthorized());
        web.perform(get("/api/v1/nurses/3202").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nurseId").value("3202"));
        web.perform(get("/api/v1/nurses/999").header("Authorization", admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));

        web.perform(get("/api/v1/nurses/3202").header("Authorization", self)).andExpect(status().isOk());
        web.perform(get("/api/v1/nurses/3201").header("Authorization", self))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));

        web.perform(get("/api/v1/nurses/3202").header("Authorization", headNurse)).andExpect(status().isOk());
        web.perform(get("/api/v1/nurses/3204").header("Authorization", headNurse)).andExpect(status().isOk());
        web.perform(get("/api/v1/nurses/3203").header("Authorization", headNurse))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));
        web.perform(get("/api/v1/nurses/3202").header("Authorization", patient))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCreatesUpdatesAndChangesNurseStatus() throws Exception {
        String admin = login("demo_admin");
        String patient = login("demo_patient");
        String body = """
                {"userId":"9013","employeeNo":"N005","departmentId":"202","gender":"FEMALE","nurseType":"BOTH","title":"护师"}
                """;

        web.perform(post("/api/v1/nurses").header("Authorization", patient)
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        var created = web.perform(post("/api/v1/nurses").header("Authorization", admin)
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.nurseId").isString())
                .andExpect(jsonPath("$.data.userId").value("9013"))
                .andExpect(jsonPath("$.data.nurseName").value("测试护士13"))
                .andExpect(jsonPath("$.data.employeeNo").value("N005"))
                .andExpect(jsonPath("$.data.departmentName").value("外科"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andReturn();
        String newId = json.readTree(created.getResponse().getContentAsString()).at("/data/nurseId").asText();

        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("N005", "N006")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("9013", "9014")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        // 无 NURSE 角色、账号停用、科室无效、枚举非法
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("9013", "1002").replace("N005", "N007")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("9013", "9015").replace("N005", "N008")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("202", "999").replace("N005", "N009")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("202", "204").replace("N005", "N010")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/nurses").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("BOTH", "NIGHT").replace("N005", "N011")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));

        // NUR-04 更新，不改绑账号
        web.perform(put("/api/v1/nurses/3202").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"N002X","departmentId":"202","gender":"MALE","nurseType":"BOTH","title":"主管护师"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("1007"))
                .andExpect(jsonPath("$.data.nurseName").value("陈护士"))
                .andExpect(jsonPath("$.data.employeeNo").value("N002X"))
                .andExpect(jsonPath("$.data.departmentId").value("202"))
                .andExpect(jsonPath("$.data.departmentName").value("外科"))
                .andExpect(jsonPath("$.data.gender").value("MALE"))
                .andExpect(jsonPath("$.data.nurseType").value("BOTH"))
                .andExpect(jsonPath("$.data.title").value("主管护师"));
        web.perform(put("/api/v1/nurses/3202").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"N001","departmentId":"202","gender":"MALE","nurseType":"BOTH"}
                                """))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(put("/api/v1/nurses/999").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"N099","departmentId":"201","gender":"MALE","nurseType":"BOTH"}
                                """))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(put("/api/v1/nurses/3202").header("Authorization", patient).contentType("application/json")
                        .content("""
                                {"employeeNo":"N002X","departmentId":"201","gender":"FEMALE","nurseType":"OUTPATIENT"}
                                """))
                .andExpect(status().isForbidden());

        // NUR-05 状态
        web.perform(patch("/api/v1/nurses/3202/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"LEFT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nurseId").value("3202"))
                .andExpect(jsonPath("$.data.status").value("LEFT"));
        web.perform(patch("/api/v1/nurses/3202/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"LEFT\"}"))
                .andExpect(status().isOk());
        web.perform(patch("/api/v1/nurses/3202/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"GONE\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(patch("/api/v1/nurses/999/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"LEFT\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(patch("/api/v1/nurses/3202/status").header("Authorization", patient)
                        .contentType("application/json").content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isForbidden());
        org.junit.jupiter.api.Assertions.assertNotNull(newId);
    }

    @Test
    void internalNurseEndpointsReturnBriefsAndMappings() throws Exception {
        String patient = login("demo_patient");
        web.perform(get("/internal/v1/nurses/3202")).andExpect(status().isForbidden());
        web.perform(get("/internal/v1/nurses/3202").header("Authorization", patient)).andExpect(status().isForbidden());

        web.perform(get("/internal/v1/nurses/3202").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nurseId").value("3202"))
                .andExpect(jsonPath("$.data.userId").value("1007"))
                .andExpect(jsonPath("$.data.employeeNo").value("N002"))
                .andExpect(jsonPath("$.data.nurseName").value("陈护士"))
                .andExpect(jsonPath("$.data.departmentId").value("201"))
                .andExpect(jsonPath("$.data.departmentName").value("内科"))
                .andExpect(jsonPath("$.data.nurseType").value("OUTPATIENT"))
                .andExpect(jsonPath("$.data.title").value("护师"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        web.perform(get("/internal/v1/nurses/3203").header("X-Service-Token", secret))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.title").doesNotExist());
        web.perform(get("/internal/v1/nurses/999").header("X-Service-Token", secret))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));

        web.perform(get("/internal/v1/nurses").param("nurseType", "INPATIENT").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3203", "3204")))
                .andExpect(jsonPath("$.data.total").value(3));
        web.perform(get("/internal/v1/nurses").param("departmentId", "201").param("status", "ACTIVE")
                        .header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3201", "3202", "3204")));
        web.perform(get("/internal/v1/nurses").param("page", "2").param("size", "2").header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.items[*].nurseId", contains("3203", "3204")))
                .andExpect(jsonPath("$.data.total").value(4));
        web.perform(get("/internal/v1/nurses").param("nurseType", "BAD").header("X-Service-Token", secret))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/internal/v1/nurses").param("status", "BAD").header("X-Service-Token", secret))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));

        web.perform(get("/internal/v1/nurses/by-user/1007").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nurseId").value("3202"))
                .andExpect(jsonPath("$.data.departmentId").value("201"))
                .andExpect(jsonPath("$.data.nurseType").value("OUTPATIENT"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        web.perform(get("/internal/v1/nurses/by-user/1002").header("X-Service-Token", secret))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(get("/internal/v1/nurses/by-user/1007")).andExpect(status().isForbidden());
    }
}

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
class DoctorApiTest {
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    static final String secret = UUID.randomUUID().toString();
    static final String password = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url",
                () -> "jdbc:h2:mem:carelink_mstaff_doctor;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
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
        db.update("DELETE FROM doctor_department");
        db.update("DELETE FROM doctor");
        db.update("DELETE FROM department");
        db.update("DELETE FROM sys_user_role WHERE user_id IN (9001,9002,9003,9004)");
        db.update("DELETE FROM sys_user WHERE id IN (9001,9002,9003,9004)");

        db.update("UPDATE sys_user SET real_name='管理员' WHERE id=1001");
        db.update("UPDATE sys_user SET real_name='患者甲' WHERE id=1002");
        db.update("UPDATE sys_user SET real_name='张医生' WHERE id=1003");
        db.update("UPDATE sys_user SET real_name='李医生' WHERE id=1004");
        db.update("UPDATE sys_user SET real_name='王检验' WHERE id=1005");
        db.update("UPDATE sys_user SET real_name='赵药师' WHERE id=1006");
        db.update("UPDATE sys_user SET real_name='陈护士', status='ENABLED' WHERE id=1007");
        db.update("UPDATE sys_user SET status='ENABLED' WHERE id=1001");
        db.update("INSERT INTO sys_user (id, username, password, real_name, status, deleted) VALUES (9001,'test_inactive','x','停用医生','ENABLED',0)");
        db.update("INSERT INTO sys_user_role(id,user_id,role_id) VALUES (9101,9001,103)");

        insertDept(201, "INTERNAL", "内科", 1, "ENABLED", 0);
        insertDept(202, "SURGERY", "外科", 2, "ENABLED", 0);
        insertDept(203, "INTERNAL_OUT", "内科门诊", 3, "ENABLED", 0);
        insertDept(204, "LAB", "检验科", 4, "DISABLED", 0);

        insertDoctor(3001, 1003, "D001", "MALE", "主治医师", "心血管", "[\"高血压\",\"冠心病\"]", "简介", "ACTIVE");
        insertDoctor(3002, 1004, "D002", "FEMALE", "主任医师", "普外", "[\"阑尾炎\"]", null, "ACTIVE");
        insertDoctor(3003, 1005, "D003", "UNKNOWN", null, "检验", "[]", null, "ACTIVE");
        insertDoctor(3004, 1006, "D004", "MALE", "药师", "药学", "[]", null, "ACTIVE");
        insertDoctor(3005, 9001, "D005", "FEMALE", "副主任医师", "内科", "[]", null, "INACTIVE");

        insertRelation(4101, 3001, 201, 1, 1, "ENABLED");
        insertRelation(4102, 3001, 202, 0, 0, "ENABLED");
        insertRelation(4103, 3002, 202, 1, 1, "ENABLED");
        insertRelation(4104, 3003, 203, 1, 1, "ENABLED");
        insertRelation(4105, 3004, 201, 1, 0, "ENABLED");
        insertRelation(4106, 3005, 201, 1, 1, "ENABLED");
        insertRelation(4107, 3001, 204, 0, 1, "ENABLED");
    }

    void insertDept(long id, String code, String name, int sort, String status, int deleted) {
        db.update("INSERT INTO department (id, department_code, department_name, keywords, sort_order, status, deleted) VALUES (?,?,?,'[]',?,?,?)",
                id, code, name, sort, status, deleted);
    }

    void insertDoctor(long id, long userId, String employeeNo, String gender, String title, String specialty,
                      String tags, String introduction, String status) {
        db.update("""
                INSERT INTO doctor (id, user_id, employee_no, gender, title, specialty, specialty_tags, introduction, status, deleted)
                VALUES (?,?,?,?,?,?,?,?,?,0)
                """, id, userId, employeeNo, gender, title, specialty, tags, introduction, status);
    }

    void insertRelation(long id, long doctorId, long departmentId, int primary, int outpatient, String status) {
        db.update("INSERT INTO doctor_department (id, doctor_id, department_id, is_primary, outpatient_enabled, status) VALUES (?,?,?,?,?,?)",
                id, doctorId, departmentId, primary, outpatient, status);
    }

    @Test
    void patientSeesOnlyOutpatientQualifiedDoctorsAndDepartments() throws Exception {
        web.perform(get("/api/v1/doctors")).andExpect(status().isUnauthorized());
        String token = login("demo_patient");

        web.perform(get("/api/v1/doctors").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.items[0].doctorName").value("张医生"))
                .andExpect(jsonPath("$.data.items[0].title").value("主治医师"))
                .andExpect(jsonPath("$.data.items[0].specialtyTags", contains("高血压", "冠心病")))
                .andExpect(jsonPath("$.data.items[0].introduction").value("简介"))
                .andExpect(jsonPath("$.data.items[0].userId").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].employeeNo").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].gender").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].avatar").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].departments", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].departments[0].departmentId").value("201"))
                .andExpect(jsonPath("$.data.items[0].departments[0].departmentName").value("内科"))
                .andExpect(jsonPath("$.data.items[0].departments[0].isPrimary").value(true))
                .andExpect(jsonPath("$.data.items[0].departments[0].outpatientEnabled").value(true))
                .andExpect(jsonPath("$.data.items[1].departments[*].departmentId", contains("202")));

        web.perform(get("/api/v1/doctors").param("departmentId", "202").header("Authorization", token))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3002")));
        web.perform(get("/api/v1/doctors").param("departmentId", "201").param("keyword", "心").header("Authorization", token))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001")));
        web.perform(get("/api/v1/doctors").param("keyword", "主治").header("Authorization", token))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001")));
        // 非管理员传入管理员筛选条件不会扩大可见范围
        web.perform(get("/api/v1/doctors").param("status", "INACTIVE").param("roleCode", "EXAM_DOCTOR")
                        .param("outpatientOnly", "false").header("Authorization", token))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")));

        web.perform(get("/api/v1/doctors").param("status", "BROKEN").header("Authorization", token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/api/v1/doctors").param("size", "101").header("Authorization", token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/api/v1/doctors").param("page", "0").header("Authorization", token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
    }

    @Test
    void adminSeesAllDoctorsAndCanUseAdminFilters() throws Exception {
        String admin = login("demo_admin");
        web.perform(get("/api/v1/doctors").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002", "3003", "3004", "3005")))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.items[0].userId").value("1003"))
                .andExpect(jsonPath("$.data.items[0].employeeNo").value("D001"))
                .andExpect(jsonPath("$.data.items[0].gender").value("MALE"))
                .andExpect(jsonPath("$.data.items[0].departments", hasSize(2)))
                .andExpect(jsonPath("$.data.items[0].departments[*].departmentId", contains("201", "202")));

        web.perform(get("/api/v1/doctors").param("status", "INACTIVE").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3005")));
        web.perform(get("/api/v1/doctors").param("roleCode", "EXAM_DOCTOR").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3003")));
        web.perform(get("/api/v1/doctors").param("roleCode", "PHARMACIST").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3004")));
        web.perform(get("/api/v1/doctors").param("roleCode", "DOCTOR").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")));
        web.perform(get("/api/v1/doctors").param("outpatientOnly", "true").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")))
                .andExpect(jsonPath("$.data.items[0].departments[*].departmentId", contains("201")));
        web.perform(get("/api/v1/doctors").param("departmentId", "202").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002")))
                .andExpect(jsonPath("$.data.items[0].departments[*].departmentId", contains("202")));
        web.perform(get("/api/v1/doctors").param("roleCode", "BAD").header("Authorization", admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(get("/api/v1/doctors").param("page", "3").param("size", "2").header("Authorization", admin))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3005")))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.page").value(3));
    }

    @Test
    void detailRespectsVisibilityAndMeOnlyMapsCurrentAccount() throws Exception {
        String patient = login("demo_patient");
        web.perform(get("/api/v1/doctors/3001").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.userId").doesNotExist())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("201")));
        web.perform(get("/api/v1/doctors/3003").header("Authorization", patient))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(get("/api/v1/doctors/3005").header("Authorization", patient))
                .andExpect(status().isNotFound());
        web.perform(get("/api/v1/doctors/999").header("Authorization", patient))
                .andExpect(status().isNotFound());
        web.perform(get("/api/v1/doctors/3001")).andExpect(status().isUnauthorized());

        String admin = login("demo_admin");
        web.perform(get("/api/v1/doctors/3005").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("9001"))
                .andExpect(jsonPath("$.data.employeeNo").value("D005"))
                .andExpect(jsonPath("$.data.gender").value("FEMALE"))
                .andExpect(jsonPath("$.data.status").value("INACTIVE"));

        String doctor = login("demo_doctor");
        web.perform(get("/api/v1/doctors/me").header("Authorization", doctor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.userId").value("1003"))
                .andExpect(jsonPath("$.data.employeeNo").value("D001"))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("201", "202")));
        String exam = login("demo_exam");
        web.perform(get("/api/v1/doctors/me").header("Authorization", exam))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.doctorId").value("3003"));

        web.perform(get("/api/v1/doctors/me").header("Authorization", patient))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));
        web.perform(get("/api/v1/doctors/me").header("Authorization", login("demo_nurse")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));
    }

    @Test
    void internalDoctorEndpointsApplyRoleDepartmentAndOutpatientFilters() throws Exception {
        String patient = login("demo_patient");
        web.perform(get("/internal/v1/doctors/3001")).andExpect(status().isForbidden());
        web.perform(get("/internal/v1/doctors/3001").header("Authorization", patient)).andExpect(status().isForbidden());

        web.perform(get("/internal/v1/doctors/3001").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.doctorName").value("张医生"))
                .andExpect(jsonPath("$.data.specialtyTags", contains("高血压", "冠心病")))
                .andExpect(jsonPath("$.data.departments", hasSize(2)))
                .andExpect(jsonPath("$.data.userId").doesNotExist())
                .andExpect(jsonPath("$.data.employeeNo").doesNotExist());
        web.perform(get("/internal/v1/doctors/3001").param("departmentId", "202").param("outpatientOnly", "true")
                        .header("X-Service-Token", secret))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(get("/internal/v1/doctors/3001").param("departmentId", "201").param("outpatientOnly", "true")
                        .header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("201")));
        web.perform(get("/internal/v1/doctors/3003").param("roleCode", "EXAM_DOCTOR").header("X-Service-Token", secret))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.doctorId").value("3003"));
        web.perform(get("/internal/v1/doctors/3003").param("roleCode", "DOCTOR").header("X-Service-Token", secret))
                .andExpect(status().isNotFound());
        web.perform(get("/internal/v1/doctors/3003").param("outpatientOnly", "true").header("X-Service-Token", secret))
                .andExpect(status().isNotFound());
        web.perform(get("/internal/v1/doctors/3004").param("roleCode", "PHARMACIST").header("X-Service-Token", secret))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.doctorId").value("3004"));
        web.perform(get("/internal/v1/doctors/3001").param("roleCode", "BAD").header("X-Service-Token", secret))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));

        String search = "/internal/v1/doctors/search";
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"departmentIds\":[\"202\"],\"outpatientOnly\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3002")))
                .andExpect(jsonPath("$.data.total").value(1));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"roleCode\":\"EXAM_DOCTOR\"}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3003")));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"departmentIds\":[\"203\"],\"roleCode\":\"EXAM_DOCTOR\"}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3003")));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"enabled\":true}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001", "3002", "3003", "3004")));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3005")));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"doctorIds\":[\"3002\",\"3005\"],\"outpatientOnly\":true}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3002")));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"page\":2,\"size\":2}"))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3003", "3004")))
                .andExpect(jsonPath("$.data.total").value(5));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"roleCode\":\"BAD\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post(search).header("X-Service-Token", secret).contentType("application/json")
                        .content("{\"page\":1,\"size\":101}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post(search).header("Authorization", patient).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());

        web.perform(get("/internal/v1/doctors/by-user/1003").header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        web.perform(get("/internal/v1/doctors/by-user/9999").header("X-Service-Token", secret))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(get("/internal/v1/doctors/by-user/1003")).andExpect(status().isForbidden());
    }

    void insertUser(long id, String roleId) {
        db.update("INSERT INTO sys_user (id, username, password, real_name, status, deleted) VALUES (?,?, 'x', ?, 'ENABLED', 0)",
                id, "test_" + id, "测试用户" + id);
        db.update("INSERT INTO sys_user_role(id, user_id, role_id) VALUES (?,?,?)", id + 100, id, Long.parseLong(roleId));
    }

    @Test
    void adminCreatesDoctorProfileWithAffiliation() throws Exception {
        String admin = login("demo_admin");
        String patient = login("demo_patient");
        insertUser(9002, "103"); // DOCTOR
        insertUser(9003, "104"); // EXAM_DOCTOR
        insertUser(9004, "103"); // DOCTOR

        String body = """
                {"userId":"9002","employeeNo":"D006","gender":"MALE","title":"医师","specialty":"骨科",
                 "specialtyTags":["骨折"],"introduction":"简介",
                 "departmentIds":["201","202"],"primaryDepartmentId":"202","outpatientDepartmentIds":["202"]}
                """;
        web.perform(post("/api/v1/doctors").header("Authorization", patient)
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        var created = web.perform(post("/api/v1/doctors").header("Authorization", admin)
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.doctorId").isString())
                .andExpect(jsonPath("$.data.userId").value("9002"))
                .andExpect(jsonPath("$.data.employeeNo").value("D006"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.specialtyTags", contains("骨折")))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("202", "201")))
                .andExpect(jsonPath("$.data.departments[0].isPrimary").value(true))
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(true))
                .andExpect(jsonPath("$.data.departments[1].isPrimary").value(false))
                .andExpect(jsonPath("$.data.departments[1].outpatientEnabled").value(false))
                .andReturn();
        String newId = json.readTree(created.getResponse().getContentAsString()).at("/data/doctorId").asText();
        web.perform(get("/api/v1/doctors/" + newId).header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("202")));

        // 账号重复建档、工号重复、账号无医护角色
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("D006", "D099")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("9002", "9004").replace("\"outpatientDepartmentIds\":[\"202\"]", "\"outpatientDepartmentIds\":[]")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(body.replace("9002", "1007").replace("D006", "D008")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));

        // 检查类角色不能开通门诊；不开门诊可以建档
        String examBody = """
                {"userId":"9003","employeeNo":"D007","gender":"UNKNOWN",
                 "departmentIds":["201"],"primaryDepartmentId":"201"}
                """;
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(examBody.replace("}", ",\"outpatientDepartmentIds\":[\"201\"]}")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(examBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(false));

        // 越界、重复、主科室不属于集合、科室无效
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content(examBody.replace("}", ",\"outpatientDepartmentIds\":[\"203\"]}")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"userId":"9003","employeeNo":"D011","gender":"MALE","departmentIds":["201","201"],"primaryDepartmentId":"201"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"userId":"9003","employeeNo":"D012","gender":"MALE","departmentIds":["201"],"primaryDepartmentId":"202"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"userId":"9003","employeeNo":"D013","gender":"MALE","departmentIds":["999"],"primaryDepartmentId":"999"}
                                """))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"userId":"9003","employeeNo":"D014","gender":"MALE","departmentIds":["204"],"primaryDepartmentId":"204"}
                                """))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(post("/api/v1/doctors").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"userId":"9003","employeeNo":"D015","gender":"OTHER","departmentIds":["201"],"primaryDepartmentId":"201"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
    }

    @Test
    void adminUpdatesProfileStatusAndDepartments() throws Exception {
        String admin = login("demo_admin");
        String patient = login("demo_patient");

        web.perform(put("/api/v1/doctors/3001").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"D001","gender":"MALE","title":"副主任医师","specialty":"心内","specialtyTags":[],"introduction":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("副主任医师"))
                .andExpect(jsonPath("$.data.specialty").value("心内"))
                .andExpect(jsonPath("$.data.specialtyTags", hasSize(0)))
                .andExpect(jsonPath("$.data.introduction").doesNotExist())
                .andExpect(jsonPath("$.data.employeeNo").value("D001"));
        web.perform(put("/api/v1/doctors/3001").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"D002","gender":"MALE"}
                                """))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));
        web.perform(put("/api/v1/doctors/999").header("Authorization", admin).contentType("application/json")
                        .content("""
                                {"employeeNo":"D001","gender":"MALE"}
                                """))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(45004));
        web.perform(put("/api/v1/doctors/3001").header("Authorization", patient).contentType("application/json")
                        .content("""
                                {"employeeNo":"D001","gender":"MALE"}
                                """))
                .andExpect(status().isForbidden());

        web.perform(patch("/api/v1/doctors/3002/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3002"))
                .andExpect(jsonPath("$.data.status").value("INACTIVE"));
        web.perform(get("/api/v1/doctors").header("Authorization", patient))
                .andExpect(jsonPath("$.data.items[*].doctorId", contains("3001")));
        web.perform(patch("/api/v1/doctors/3002/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"BROKEN\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(patch("/api/v1/doctors/999/status").header("Authorization", admin)
                        .contentType("application/json").content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isNotFound());

        // 省略门诊列表：保留仍有效关系原开关，新建/重新启用默认关闭
        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\",\"203\"],\"primaryDepartmentId\":\"203\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.doctorId").value("3001"))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("203", "201")))
                .andExpect(jsonPath("$.data.departments[0].isPrimary").value(true))
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(false))
                .andExpect(jsonPath("$.data.departments[1].isPrimary").value(false))
                .andExpect(jsonPath("$.data.departments[1].outpatientEnabled").value(true));
        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\",\"202\",\"203\"],\"primaryDepartmentId\":\"203\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("203", "201", "202")))
                .andExpect(jsonPath("$.data.departments[2].outpatientEnabled").value(false));

        // 显式门诊列表：只有列出的科室开通，未列出的关系停用
        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\",\"203\"],\"primaryDepartmentId\":\"201\",\"outpatientDepartmentIds\":[\"203\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("201", "203")))
                .andExpect(jsonPath("$.data.departments[0].isPrimary").value(true))
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(false))
                .andExpect(jsonPath("$.data.departments[1].outpatientEnabled").value(true));
        web.perform(get("/api/v1/doctors/3001").header("Authorization", patient))
                .andExpect(jsonPath("$.data.departments[*].departmentId", contains("203")));

        // 非 DOCTOR 角色不能开通门诊
        web.perform(put("/api/v1/doctors/3003/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"203\"],\"primaryDepartmentId\":\"203\",\"outpatientDepartmentIds\":[\"203\"]}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(put("/api/v1/doctors/3003/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"203\"],\"primaryDepartmentId\":\"203\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departments[0].outpatientEnabled").value(false));

        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\"],\"primaryDepartmentId\":\"201\",\"outpatientDepartmentIds\":[\"202\"]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\"]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(45001));
        web.perform(put("/api/v1/doctors/3001/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"999\"],\"primaryDepartmentId\":\"999\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(45006));
        web.perform(put("/api/v1/doctors/999/departments").header("Authorization", admin)
                        .contentType("application/json")
                        .content("{\"departmentIds\":[\"201\"],\"primaryDepartmentId\":\"201\"}"))
                .andExpect(status().isNotFound());
    }
}

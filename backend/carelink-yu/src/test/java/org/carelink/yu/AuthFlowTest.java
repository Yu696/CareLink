package org.carelink.yu;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.carelink.example.TeamAccessExample;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
@Import(TeamAccessExample.class)
class AuthFlowTest {
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    static final String secret = UUID.randomUUID().toString();
    static final String password = UUID.randomUUID().toString();
    static final String ROOT = "/api/v1/auth/";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("carelink.service-token", () -> secret);
        props.add("carelink.demo-password", () -> password);
    }

    String login(String name, String pass) throws Exception {
        var result = web.perform(post(ROOT+"login").contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("username", name, "password", pass))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").isString())
                .andExpect(jsonPath("$.data.password").doesNotExist()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).at("/data/token").asText();
    }

    @Test
    void teamAccessExample() throws Exception {
        String path = "/api/v1/example/doctor";
        web.perform(get(path)).andExpect(status().isUnauthorized());
        String patient = login("demo_patient", password);
        web.perform(get(path).header("Authorization", patient).header("X-Role", "DOCTOR"))
                .andExpect(status().isForbidden());
        String doctor = login("demo_doctor", password);
        web.perform(get(path).header("Authorization", doctor)
                        .header("X-Request-Id", "team-check").param("userId", "1001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value("1003"))
                .andExpect(jsonPath("$.traceId").value("team-check"))
                .andExpect(jsonPath("$.data.sessionId").doesNotExist());
    }

    @Test
    void patientLifecycle() throws Exception {
        String body = """
            {"username":"Test_One","password":"%s","phone":"13800000000","roles":["ADMIN"],"roleIds":[101]}
            """.formatted(password);
        web.perform(post(ROOT+"register").contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.userId").isString())
                .andExpect(jsonPath("$.code").value(200));
        web.perform(post(ROOT+"register").contentType("application/json").content(body))
                .andExpect(status().isConflict());
        String token = login("test_one", password);
        String second = login("Test_One", password);
        web.perform(get(ROOT+"me").header("Authorization", token).header("X-Request-Id", "test-1"))
                .andExpect(status().isOk()).andExpect(header().string("X-Request-Id","test-1"))
                .andExpect(jsonPath("$.traceId").value("test-1")).andExpect(jsonPath("$.data.roles.length()").value(1))
                .andExpect(jsonPath("$.data.roles[0]").value("PATIENT"))
                .andExpect(jsonPath("$.data.phone").value("138****0000"))
                .andExpect(jsonPath("$.data.password").doesNotExist());
        web.perform(get("/api/v1/roles").header("Authorization", token).header("X-Role","ADMIN"))
                .andExpect(status().isForbidden());
        String changed = UUID.randomUUID().toString();
        var change = put(ROOT+"password").header("Authorization", token).contentType("application/json");
        web.perform(change.content("""
                {"oldPassword":"invalid","newPassword":"%s"}
                """.formatted(changed))).andExpect(status().isUnprocessableEntity());
        web.perform(change.content("""
                {"oldPassword":"%s","newPassword":"%s"}
                """.formatted(password, changed))).andExpect(status().isOk());
        for (String old : java.util.List.of(token, second)) {
            web.perform(get(ROOT+"me").header("Authorization", old)).andExpect(status().isUnauthorized());
        }
        String fresh = login("test_one", changed);
        web.perform(post(ROOT+"logout").header("Authorization", fresh)).andExpect(status().isOk());
        web.perform(get(ROOT+"me").header("Authorization", fresh)).andExpect(status().isUnauthorized());
    }

    @Test
    void rolesAreLiveAndInternalScopeIsSeparate() throws Exception {
        String token = login("demo_admin", password);
        web.perform(get("/api/v1/roles").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(11));
        db.update("DELETE FROM sys_user_role WHERE user_id=1001");
        web.perform(get("/api/v1/roles").header("Authorization", token)).andExpect(status().isForbidden());
        db.update("UPDATE sys_user SET status='DISABLED' WHERE id=1001");
        web.perform(get(ROOT+"me").header("Authorization", token)).andExpect(status().isUnauthorized());
        var lookup = get("/internal/v1/users/1003");
        web.perform(lookup.header("Authorization", token)).andExpect(status().isForbidden());
        web.perform(lookup.header("X-Service-Token", secret)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("1003")).andExpect(jsonPath("$.data.phone").doesNotExist())
                .andExpect(jsonPath("$.data.username").doesNotExist());
    }

    @Test
    void rejectsInvalidCredentialsAndInvalidInput() throws Exception {
        web.perform(get(ROOT+"me").header("Authorization","Bearer bad")).andExpect(status().isUnauthorized());
        web.perform(get(ROOT+"me")).andExpect(status().isUnauthorized());
        web.perform(post(ROOT+"login").contentType("application/json")
                .content("{\"username\":\"demo_patient\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
        web.perform(post(ROOT+"register").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        web.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login']").exists());
    }
}

package org.carelink.yu.schedule.support;

import org.carelink.yu.auth.AuthService;
import org.carelink.yu.auth.LoginUser;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * 余组业务接口集成测试基类（排班模块使用，不改动组长公共模块/依赖）：
 * - 启动完整 YuApplication，连接个人开发库 carelink-yu-dev（127.0.0.1:13307 / carelink_yu）；
 * - 关闭 Flyway（个人库已由 python database/dev.py --demo 迁移到 V11）与 Nacos，无需 Redis；
 * - 用 @MockBean 替换 AuthService.authenticate，通过 Authorization: Bearer test.<userId>.<ROLE1,ROLE2>
 *   经组长真实 SecurityConfig 过滤器建立登录态（角色/401/403 仍由组长安全链路校验）；
 * - 测试方法事务默认回滚，不污染演示数据；
 * - 密码优先取环境变量 MYSQL_PASSWORD（兼容 DB_PASSWORD），否则读取 ~/.carelink/yu-dev/mysql_app。
 * 运行前需先执行 python database/dev.py --demo 并保持容器运行。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
public abstract class AbstractDbIntegrationTest {

    private static final String TEST_TOKEN_PREFIX = "Bearer test.";

    private static final String JWT_KEY = Base64.getEncoder()
            .encodeToString(UUID.randomUUID().toString().repeat(2).getBytes(StandardCharsets.UTF_8));

    @Autowired
    protected MockMvc mockMvc;

    @MockBean
    protected AuthService authService;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        String host = System.getenv().getOrDefault("MYSQL_HOST", "127.0.0.1");
        String port = System.getenv().getOrDefault("MYSQL_PORT", "13307");
        String user = System.getenv().getOrDefault("MYSQL_USER", "carelink_app");
        registry.add("spring.datasource.url", () -> "jdbc:mysql://" + host + ":" + port
                + "/carelink_yu?sslMode=REQUIRED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", AbstractDbIntegrationTest::resolvePassword);
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.cloud.nacos.discovery.enabled", () -> "false");
        registry.add("spring.cloud.nacos.config.enabled", () -> "false");
        registry.add("spring.cloud.nacos.config.import-check.enabled", () -> "false");
        registry.add("spring.data.redis.repositories.enabled", () -> "false");
        registry.add("carelink.jwt-key", () -> JWT_KEY);
        registry.add("carelink.services.shen", () -> UUID.randomUUID().toString().replace("-", ""));
    }

    @BeforeEach
    void stubTestAuthentication() {
        Mockito.when(authService.authenticate(Mockito.anyString())).thenAnswer(invocation -> parseToken(invocation.getArgument(0)));
    }

    private static LoginUser parseToken(String bearer) {
        if (bearer == null || !bearer.startsWith(TEST_TOKEN_PREFIX)) {
            throw new org.carelink.common.BusinessException(org.carelink.common.ErrorCode.UNAUTHORIZED);
        }
        String payload = bearer.substring(TEST_TOKEN_PREFIX.length());
        String[] parts = payload.split("\\.", 2);
        Long userId = Long.valueOf(parts[0]);
        List<String> roles = parts.length < 2 || parts[1].isBlank()
                ? List.of()
                : Arrays.stream(parts[1].split(",")).map(String::trim).toList();
        return new LoginUser(userId, "test-" + userId, roles, "test-session");
    }

    private static String resolvePassword() {
        String env = System.getenv("MYSQL_PASSWORD");
        if (env == null || env.isBlank()) {
            env = System.getenv("DB_PASSWORD");
        }
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        Path file = Path.of(System.getProperty("user.home"), ".carelink", "yu-dev", "mysql_app");
        try {
            return Files.readString(file, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException("未找到数据库密码：请设置 MYSQL_PASSWORD 或先运行 python database/dev.py --demo", e);
        }
    }

    /** 注入 ADMIN 登录态（userId=1001 演示管理员），通过真实 SecurityConfig 过滤链。 */
    protected static RequestPostProcessor asAdmin() {
        return bearer("test.1001.ADMIN");
    }

    /** 注入 DOCTOR 登录态；演示医生映射：1003 → doctorId 3001，1004 → 3002。 */
    protected static RequestPostProcessor asDoctor(long userId) {
        return bearer("test." + userId + ".DOCTOR");
    }

    protected static RequestPostProcessor asRole(long userId, String... roles) {
        return bearer("test." + userId + "." + String.join(",", roles));
    }

    private static RequestPostProcessor bearer(String token) {
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }
}

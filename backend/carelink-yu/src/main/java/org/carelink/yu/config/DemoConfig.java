package org.carelink.yu.config;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.carelink.yu.auth.SessionStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@Profile("demo & !nacos")
public class DemoConfig {
    @Bean
    SessionStore demoSessions() {
        record Entry(String value, Instant until) {}
        var data = new ConcurrentHashMap<String, Entry>();
        return new SessionStore() {
            public void put(String id, String value, Duration ttl) {
                data.values().removeIf(item -> item.until().isBefore(Instant.now()));
                data.put(id, new Entry(value, Instant.now().plus(ttl)));
            }
            public String get(String id) {
                var entry = data.get(id);
                return entry != null && entry.until().isAfter(Instant.now()) ? entry.value() : null;
            }
            public String take(String id) {
                var entry = data.remove(id);
                return entry != null && entry.until().isAfter(Instant.now()) ? entry.value() : null;
            }
            public void remove(String id) { data.remove(id); }
        };
    }

    @Bean
    SmartInitializingSingleton seed(JdbcTemplate db, PasswordEncoder encoder,
                                     @Value("${carelink.demo-password}") String password) throws java.io.IOException {
        var seed = new ClassPathResource("db/migration/V11__init_basic_data.sql")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        // Finish seeding before the web server accepts the first login request.
        return () -> {
            int start = seed.indexOf("INSERT INTO sys_role");
            db.execute(seed.substring(start, seed.indexOf(';', start)));
            if (password.isBlank()) return;
            var names = new String[]{"admin", "patient", "doctor", "surgeon", "exam", "pharmacy", "nurse"};
            for (int i = 0; i < names.length; i++) {
                db.update("INSERT INTO sys_user (id, username, password, real_name) VALUES (?,?,?,?)",
                        1001+i, "demo_"+names[i], encoder.encode(password), "演示用户 " + (i+1));
            }
            db.update("""
                    INSERT INTO sys_user_role(id,user_id,role_id) VALUES
                    (1101,1001,101),(1102,1002,102),(1103,1003,103),(1104,1003,108),
                    (1105,1003,104),(1106,1004,103),(1107,1004,109),(1108,1005,104),
                    (1109,1006,106),(1110,1007,105)
                    """);
        };
    }
}

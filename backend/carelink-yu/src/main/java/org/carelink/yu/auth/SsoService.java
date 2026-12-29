package org.carelink.yu.auth;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.system.RoleMapper;
import org.carelink.yu.system.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class SsoService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration TTL = Duration.ofSeconds(60);
    private final Map<String, Destination> destinations = new LinkedHashMap<>();
    private final JdbcTemplate db;
    private final UserMapper users;
    private final RoleMapper roles;
    private final SessionStore store;
    private final JwtUtils jwt;

    private record Destination(ServiceIdentity service, String url) {}
    public record Ticket(String code, String target, String callback, long expiresIn) {
        @Override public String toString() { return "Ticket[redacted]"; }
    }
    public record Profile(String userId, String username, String realName, List<String> roles,
                          String target, Instant expiresAt) {}
    public record Exchange(String token, Profile user) {
        @Override public String toString() { return "Exchange[redacted]"; }
    }

    public SsoService(JdbcTemplate db, UserMapper users, RoleMapper roles, SessionStore store, JwtUtils jwt,
                      @Value("${carelink.sso.shen:}") String shen,
                      @Value("${carelink.sso.exam:}") String exam,
                      @Value("${carelink.sso.pharmacy:}") String pharmacy) {
        this.db = db;
        this.users = users;
        this.roles = roles;
        this.store = store;
        this.jwt = jwt;
        register("outpatient", ServiceIdentity.SHEN, shen);
        register("inpatient", ServiceIdentity.SHEN, shen);
        register("exam", ServiceIdentity.LI, exam);
        register("pharmacy", ServiceIdentity.LI, pharmacy);
    }

    private void register(String target, ServiceIdentity service, String url) {
        if (url.isBlank()) return;
        URI uri = URI.create(url);
        if (uri.getHost() == null || !Set.of("http", "https").contains(uri.getScheme())
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("无效的工作台地址 " + target);
        destinations.put(target, new Destination(service, url));
    }

    public List<String> targets(long userId, List<String> roles) {
        if (destinations.isEmpty()) return List.of();
        var allowed = new ArrayList<String>();
        if (!Collections.disjoint(roles, List.of("DOCTOR", "EXAM_DOCTOR", "PHARMACIST"))) {
            var links = db.queryForList("""
                    SELECT dd.outpatient_enabled FROM doctor d
                    JOIN doctor_department dd ON dd.doctor_id=d.id AND dd.status='ENABLED'
                    JOIN department dep ON dep.id=dd.department_id AND dep.deleted=0 AND dep.status='ENABLED'
                    WHERE d.user_id=? AND d.status='ACTIVE' AND d.deleted=0
                    """, Integer.class, userId);
            if (!links.isEmpty()) {
                if (roles.contains("DOCTOR")) {
                    if (links.contains(1)) allowed.add("outpatient");
                    if (!Collections.disjoint(roles, List.of("RESIDENT", "ATTENDING", "CHIEF")))
                        allowed.add("inpatient");
                }
                if (roles.contains("EXAM_DOCTOR")) allowed.add("exam");
                if (roles.contains("PHARMACIST")) allowed.add("pharmacy");
            }
        }
        if (roles.contains("QC_OFFICER") || (roles.contains("NURSE") && db.queryForObject("""
                SELECT COUNT(*) FROM nurse n JOIN department d ON d.id=n.department_id
                WHERE n.user_id=? AND n.status='ACTIVE' AND n.deleted=0 AND d.deleted=0
                  AND d.status='ENABLED' AND n.nurse_type IN ('INPATIENT','BOTH')
                """, Integer.class, userId) > 0)) allowed.add("inpatient");
        return destinations.keySet().stream().filter(allowed::contains).toList();
    }

    public Ticket issue(String target, String bearer) {
        var user = SecurityUtils.currentUser();
        if (!targets(user.userId(), user.roles()).contains(target)) throw new BusinessException(ErrorCode.FORBIDDEN);
        var dest = destinations.get(target);
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        var code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        store.put(key(dest.service(), code), jwt.workspaceToken(bearer, dest.service(), target), TTL);
        return new Ticket(code, target, dest.url(), TTL.toSeconds());
    }

    private static String key(ServiceIdentity caller, String code) {
        return "sso:" + caller.name() + ":" + code;
    }

    public Exchange exchange(String code) {
        var token = store.take(key(ServiceIdentity.current(), code));
        if (token == null) throw new BusinessException(ErrorCode.UNAUTHORIZED);
        return new Exchange(token, profile(token));
    }

    public Profile profile(String token) {
        var id = jwt.workspace("Bearer " + token, ServiceIdentity.current());
        var user = users.selectById(id.userId());
        jwt.check(id.sessionId(), user);
        var codes = roles.enabledCodes(id.userId());
        if (!targets(id.userId(), codes).contains(id.target())) throw new BusinessException(ErrorCode.FORBIDDEN);
        return new Profile(user.getId().toString(), user.getUsername(), user.getRealName(), codes,
                id.target(), id.expiresAt());
    }

    public void logout(String token) {
        var id = jwt.workspace("Bearer " + token, ServiceIdentity.current());
        jwt.revoke(id.sessionId());
    }
}

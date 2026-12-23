package org.carelink.yu.auth;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.system.UserAccount;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class JwtUtils {
    private static final String ISSUER = "carelink-yu";
    private final SessionStore sessions;
    private final Duration ttl;
    private final SecretKey key;

    public JwtUtils(SessionStore sessions, @Value("${carelink.jwt-key}") String encodedKey,
                    @Value("${carelink.jwt-ttl}") Duration ttl, Environment env) {
        this.sessions = sessions;
        this.ttl = ttl;
        this.key = env.matchesProfiles("demo") ? Jwts.SIG.HS256.key().build()
                : Keys.hmacShaKeyFor(Base64.getDecoder().decode(encodedKey));
    }

    public String issue(UserAccount account) {
        var now = Instant.now();
        var id = UUID.randomUUID().toString();
        var token = Jwts.builder().issuer(ISSUER).subject(account.getId().toString()).id(id)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(ttl))).signWith(key).compact();
        sessions.put(id, version(account), ttl);
        return token;
    }

    public record Identity(long userId, String sessionId) {}

    public Identity parse(String bearer) {
        if (bearer == null || !bearer.startsWith("Bearer ")) throw invalid();
        try {
            var claims = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build()
                    .parseSignedClaims(bearer.substring(7)).getPayload();
            if (claims.getId() == null || claims.getExpiration() == null) throw invalid();
            return new Identity(Long.parseLong(claims.getSubject()), claims.getId());
        } catch (JwtException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    // Bind every session to the current salted password hash without exposing it in the JWT.
    private String version(UserAccount user) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return Base64.getEncoder().encodeToString(digest.digest(
                    (user.getId() + ":" + user.getPassword()).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public void check(String id, UserAccount user) {
        if (user == null || !"ENABLED".equals(user.getStatus())
                || !version(user).equals(sessions.get(id))) throw invalid();
    }

    public void revoke(String sessionId) { sessions.remove(sessionId); }

    private BusinessException invalid() { return new BusinessException(ErrorCode.UNAUTHORIZED); }
}

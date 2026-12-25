package org.carelink.yu.auth;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.*;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Optional Shen-issued grant, scoped to the operator, purpose and exact patient/record pairs. */
@Component
public class InpatientGrant {
    private final SecretKey key;

    public InpatientGrant(@Value("${CARELINK_SHEN_GRANT_KEY:}") String base64) {
        key=base64.isBlank()?null:Keys.hmacShaKeyFor(Base64.getDecoder().decode(base64));
    }

    public boolean allows(Long actor,Long patient,String purpose,Long registration,Long encounter,Long application) {
        if (key==null || ServiceIdentity.current()!=ServiceIdentity.SHEN) return false;
        Object details=SecurityContextHolder.getContext().getAuthentication().getDetails();
        if (!(details instanceof Claims claims)) return false;
        if (!String.valueOf(actor).equals(claims.getSubject()) || !purpose.equals(claims.get("purpose"))) return false;
        if (!(claims.get("items") instanceof List<?> items) || items.isEmpty()) return false;
        boolean admission=purpose.equals("INPATIENT_APPLICATION");
        if (admission && application==null && (items.size()!=1 || !"admission:create".equals(claims.get("scope")) ||
                !(claims.get("intakeRef") instanceof String ref) || ref.isBlank())) return false;
        if (!admission && encounter==null) return false;
        if ((!admission || application!=null) && !"patient:read".equals(claims.get("scope"))) return false;
        return items.stream().anyMatch(item -> item instanceof Map<?,?> row &&
                matches(row,"patientId",patient) && matches(row,"registrationId",registration) &&
                matches(row,"encounterId",encounter) && matches(row,"applicationId",application));
    }

    private boolean matches(Map<?,?> row,String field,Long value) {
        return value==null?row.get(field)==null:value>0 && value.toString().equals(Objects.toString(row.get(field),null));
    }

    public Claims parse(String token) {
        if (token==null || key==null || token.length()>16000) return null;
        try {
            var signed=Jwts.parser().verifyWith(key).requireIssuer("carelink-shen").requireAudience("carelink-yu")
                    .build().parseSignedClaims(token);
            var c=signed.getPayload();
            if (!"HS256".equals(signed.getHeader().getAlgorithm()) || c.getIssuedAt()==null || c.getExpiration()==null ||
                    c.getIssuedAt().toInstant().isAfter(Instant.now()) ||
                    c.getExpiration().toInstant().isAfter(c.getIssuedAt().toInstant().plusSeconds(300))) return null;
            return c;
        } catch (JwtException | IllegalArgumentException e) { return null; }
    }
}

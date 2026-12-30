package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Clock;
import java.util.Base64;

/** 供 LI-EXAM-02/03/04 与 LI-AI-01 在服务身份通过后调用。信任锚只取自本机配置。 */
@Component
public final class ExamReadGrant {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final RSASSAVerifier verifier;
    private final Clock clock;
    private final String expectedKid;

    @Autowired
    public ExamReadGrant(@Value("${CARELINK_EXAM_GRANT_PUBLIC_KEY_PATH:}") String path,
                         @Value("${CARELINK_EXAM_GRANT_KID:}") String expectedKid) {
        this(path, expectedKid, Clock.systemUTC());
    }

    ExamReadGrant(String path, String expectedKid, Clock clock) {
        this.expectedKid = expectedKid;
        this.clock = clock;
        this.verifier = load(path);
    }

    private static RSASSAVerifier load(String path) {
        if (path.isBlank()) return null;
        try {
            String pem = Files.readString(Path.of(path)).strip();
            String begin = "-----BEGIN PUBLIC KEY-----";
            String end = "-----END PUBLIC KEY-----";
            if (!pem.startsWith(begin) || !pem.endsWith(end)) return null;
            String encoded = pem.substring(begin.length(), pem.length() - end.length()).replaceAll("\\s", "");
            var spec = new X509EncodedKeySpec(Base64.getDecoder().decode(encoded));
            var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
            return key.getModulus().bitLength() >= 2048 ? new RSASSAVerifier(key) : null;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            // 配置不可用时仅阻断报告读取，不影响其他工作站功能。
            return null;
        }
    }

    public ReadScope authorize(HttpServletRequest request) {
        var headers = request.getHeaders("X-CareLink-Grant");
        if (!headers.hasMoreElements()) throw denied();
        String compact = headers.nextElement();
        if (headers.hasMoreElements() || compact.length() > 8192 ||
                !compact.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) throw denied();
        if (verifier == null || expectedKid.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "检查报告授权公钥或标识未配置或不可用");
        }
        try {
            var jwt = JWSObject.parse(compact);
            var header = jwt.getHeader();
            if (!expectedKid.equals(header.getKeyID()) || !JWSAlgorithm.RS256.equals(header.getAlgorithm())
                    || !header.isBase64URLEncodePayload()
                    || header.getCriticalParams() != null || !jwt.verify(verifier)) throw denied();
            JsonNode claims = JSON.readTree(jwt.getPayload().toBytes());
            JsonNode audience = claims.path("aud");
            if (audience.isArray() && audience.size() == 1) audience = audience.get(0);
            if (!"carelink-shen".equals(claims.path("iss").textValue())
                    || !"carelink-li".equals(audience.textValue())
                    || !"exam:read".equals(claims.path("scope").textValue())) throw denied();
            long now = clock.instant().getEpochSecond();
            long issued = seconds(claims.path("iat"));
            long expires = seconds(claims.path("exp"));
            if (issued > now || expires <= now || expires - issued > 300
                    || (claims.has("nbf") && seconds(claims.get("nbf")) > now)) throw denied();
            String accountId = claims.path("sub").textValue();
            if (accountId == null || accountId.isBlank()) throw denied();
            var scope = new ReadScope(id(claims.path("registrationId")), id(claims.path("patientId")));
            request.setAttribute("examReadScope", scope);
            return scope;
        } catch (ParseException | JOSEException | IOException | IllegalArgumentException e) {
            throw denied();
        }
    }

    private static long seconds(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw denied();
        return value.longValue();
    }

    private static long id(JsonNode value) {
        if (!value.isTextual() || !value.textValue().matches("[1-9][0-9]{0,18}")) throw denied();
        return Long.parseLong(value.textValue());
    }

    private static BizException denied() {
        return new BizException(ErrorCode.FORBIDDEN, "缺少可信的患者与挂号授权范围");
    }
}

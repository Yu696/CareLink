package com.carelink.li.service;

import com.carelink.li.client.YuAuthClient;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 李组工作站统一登录适配层。
 * <p>新流程：在余组统一登录后，浏览器带一次性码跳到李组接收页，李组后端用
 * {@code POST /internal/v1/auth/exchange} 换余组工作台 token；再以实时 {@code /internal/v1/auth/me}
 * 确认 {@code user.target} 和岗位权限，才建立李组本端会话。工作台 token 只保存在李组后端，
 * 浏览器只拿到本组随机会话 ID。医生/药师 identity 仍通过余组 COM-09 由 userId 换 doctorId。</p>
 */
@Service
public class SiteAuthService {

    public static final String PHARMACY = "PHARMACY";
    public static final String EXAM = "EXAM";
    public static final String TARGET_PHARMACY = "pharmacy";
    public static final String TARGET_EXAM = "exam";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_PHARMACIST = "PHARMACIST";
    public static final String ROLE_EXAM_DOCTOR = "EXAM_DOCTOR";
    public static final List<String> ROLES = List.of(ROLE_ADMIN, ROLE_PHARMACIST, ROLE_EXAM_DOCTOR);

    public static final String PHARMACY_COOKIE = "carelink_pharmacy_session";
    public static final String EXAM_COOKIE = "carelink_exam_session";

    private static final Pattern SSO_CODE = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final YuAuthClient yuAuth;
    private final SiteSessionStore sessions;

    public SiteAuthService(YuAuthClient yuAuth, SiteSessionStore sessions) {
        this.yuAuth = yuAuth;
        this.sessions = sessions;
    }

    public record IssuedSession(String sessionId, Instant expiresAt, SiteAuthDtos.AccountView account) {
        @Override
        public String toString() {
            return "IssuedSession[redacted]";
        }
    }

    public String loginUrl() {
        return yuAuth.loginUrl();
    }

    public static String cookieName(String site) {
        if (PHARMACY.equals(site)) return PHARMACY_COOKIE;
        if (EXAM.equals(site)) return EXAM_COOKIE;
        throw new BizException(ErrorCode.INVALID, "不支持的登录端");
    }

    public static String targetForSite(String site) {
        if (PHARMACY.equals(site)) return TARGET_PHARMACY;
        if (EXAM.equals(site)) return TARGET_EXAM;
        throw new BizException(ErrorCode.INVALID, "不支持的登录端");
    }

    /**
     * 一次性跳转码换码并建立李组会话：
     * 余组 exchange → 校验 user.target 与当前工作站一致 → 内部 me 实时复核 target/角色 →
     * COM-09 映射 doctorId → 生成李组随机会话。地址栏 target 不参与判定。
     */
    public IssuedSession exchange(String site, SiteAuthDtos.ExchangeRequest request) {
        requireSite(site);
        String code = request == null ? null : request.code();
        if (code == null || !SSO_CODE.matcher(code).matches()) {
            throw new BizException(ErrorCode.INVALID, "统一登录跳转码格式不正确");
        }
        String expectedTarget = targetForSite(site);
        YuAuthClient.Exchange exchanged = yuAuth.exchange(code);
        if (exchanged.token() == null || exchanged.token().isBlank() || exchanged.user() == null) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回不完整");
        }
        if (!expectedTarget.equals(exchanged.user().target())) {
            throw new BizException(ErrorCode.FORBIDDEN, "该跳转码与当前工作站入口不符，请从统一登录重新进入");
        }
        YuAuthClient.Account account = yuAuth.me(exchanged.token());
        if (account.userId() == null || account.userId().isBlank()
                || !account.userId().equals(exchanged.user().userId())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回不完整");
        }
        if (!expectedTarget.equals(account.target())) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号的岗位与工作站入口不符，请重新登录");
        }
        List<String> roles = account.roles() == null ? List.of() : account.roles();
        requireSiteRole(site, roles);
        if (account.expiresAt() == null || !account.expiresAt().isAfter(Instant.now())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "统一登录会话已失效，请重新登录");
        }
        SiteAuthDtos.AccountView view = accountView(site, account.userId(), account.username(),
                account.realName(), roles);
        String sessionId = sessions.create(site, exchanged.token(), account.expiresAt());
        return new IssuedSession(sessionId, account.expiresAt(), view);
    }

    /**
     * 用李组会话 ID 找到余组工作台 token，再调内部 me 实时校验。token 失效、角色撤销、
     * target 与本站不符都返回 null；本地会话也一并清除。
     */
    public SiteAuthDtos.AccountView session(String site, String rawSessionId) {
        if (!isSupportedSite(site) || rawSessionId == null || rawSessionId.isBlank()) {
            return null;
        }
        SiteSessionStore.Session session = sessions.get(rawSessionId);
        if (session == null || !site.equals(session.site())) {
            return null;
        }
        try {
            YuAuthClient.Account account = yuAuth.me(session.workspaceToken());
            if (account.userId() == null || account.userId().isBlank()
                    || !targetForSite(site).equals(account.target())) {
                sessions.remove(rawSessionId, session);
                return null;
            }
            List<String> roles = account.roles() == null ? List.of() : account.roles();
            if (!allowedForSite(site, roles)) {
                sessions.remove(rawSessionId, session);
                return null;
            }
            return accountView(site, account.userId(), account.username(), account.realName(), roles);
        } catch (BizException e) {
            if (e.errorCode() == ErrorCode.UNAUTHORIZED || e.errorCode() == ErrorCode.FORBIDDEN
                    || e.errorCode() == ErrorCode.NOT_FOUND) {
                sessions.remove(rawSessionId, session);
                return null;
            }
            throw e;
        }
    }

    /**
     * 先调余组内部退出接口注销余组登录会话，再清除李组本地会话。余组明确判定已失效（401）
     * 也视为退出成功；其他失败保留本地会话，避免假装已退出。
     */
    public void logout(String site, String rawSessionId) {
        if (!isSupportedSite(site) || rawSessionId == null || rawSessionId.isBlank()) return;
        SiteSessionStore.Session session = sessions.get(rawSessionId);
        if (session == null || !site.equals(session.site())) return;
        try {
            yuAuth.logout(session.workspaceToken());
        } catch (BizException e) {
            if (e.errorCode() == ErrorCode.UNAUTHORIZED) {
                sessions.remove(rawSessionId, session);
                return;
            }
            throw e;
        }
        sessions.remove(rawSessionId, session);
    }

    private SiteAuthDtos.AccountView accountView(String site, String userId, String username,
                                                  String realName, List<String> roles) {
        List<String> safeRoles = List.copyOf(roles);
        String doctorId = null;
        if (safeRoles.contains(ROLE_PHARMACIST) || safeRoles.contains(ROLE_EXAM_DOCTOR)) {
            YuAuthClient.DoctorMapping mapping = yuAuth.mapDoctor(userId)
                    .orElseThrow(() -> new BizException(ErrorCode.FORBIDDEN,
                            "余组统一账号没有关联的医生/药师档案，不能进入工作站"));
            if (!"ACTIVE".equals(mapping.status()) || mapping.doctorId() == null
                    || mapping.doctorId().isBlank()) {
                throw new BizException(ErrorCode.FORBIDDEN, "余组人员档案不是有效在职状态");
            }
            doctorId = mapping.doctorId();
        }
        String displayName = realName == null || realName.isBlank() ? username : realName;
        return new SiteAuthDtos.AccountView(userId, site, username, displayName, doctorId, null,
                safeRoles, true);
    }

    private static void requireSiteRole(String site, List<String> roles) {
        if (!allowedForSite(site, roles)) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    PHARMACY.equals(site) ? "当前余组账号没有药房药师岗位权限"
                            : "当前余组账号没有检查检验医生岗位权限");
        }
    }

    private static boolean allowedForSite(String site, List<String> roles) {
        if (PHARMACY.equals(site)) return roles.contains(ROLE_PHARMACIST);
        if (EXAM.equals(site)) return roles.contains(ROLE_EXAM_DOCTOR);
        return false;
    }

    private static void requireSite(String site) {
        if (!isSupportedSite(site)) throw new BizException(ErrorCode.INVALID, "不支持的登录端");
    }

    private static boolean isSupportedSite(String site) {
        return PHARMACY.equals(site) || EXAM.equals(site);
    }

    /**
     * 业务入参里自报的药师/检查医生 ID 必须等于当前登录账号经 COM-09 换得的 doctorId。
     * actor 为空只出现在非站点端口的单元测试上下文（MockMvc 不走站点端口）。
     */
    public static void requireSubmittedDoctor(SiteAuthDtos.AccountView actor, String submittedDoctorId) {
        if (actor == null) return;
        long claimed = PharmacistQualificationService.parseDoctorId(submittedDoctorId);
        if (actor.doctorId() == null || !actor.doctorId().equals(String.valueOf(claimed))) {
            throw new BizException(ErrorCode.FORBIDDEN, "提交的人员 ID 与当前登录账号不一致");
        }
    }
}

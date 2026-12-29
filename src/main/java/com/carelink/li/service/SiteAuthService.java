package com.carelink.li.service;

import com.carelink.li.client.YuAuthClient;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 李组工作站登录适配层：账号和密码只交给余组统一身份 AUTH-02 校验。
 * <p>登录成功拿到的余组用户令牌即工作站会话令牌；会话校验调用 AUTH-04 读取实时账号状态与角色，
 * 医生/药师身份通过余组 COM-09 由 userId 换取 doctorId（李组不自行保存账号密码，也不自行编码人员 ID）。
 * 本地不建账号表、不提供自助注册、职工账号管理与密码维护。</p>
 */
@Service
public class SiteAuthService {

    public static final String PHARMACY = "PHARMACY";
    public static final String EXAM = "EXAM";
    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_PHARMACIST = "PHARMACIST";
    public static final String ROLE_EXAM_DOCTOR = "EXAM_DOCTOR";
    public static final List<String> ROLES = List.of(ROLE_ADMIN, ROLE_PHARMACIST, ROLE_EXAM_DOCTOR);

    public static final String PHARMACY_COOKIE = "carelink_pharmacy_session";
    public static final String EXAM_COOKIE = "carelink_exam_session";

    private final YuAuthClient yuAuth;

    public SiteAuthService(YuAuthClient yuAuth) {
        this.yuAuth = yuAuth;
    }

    public static String cookieName(String site) {
        if (PHARMACY.equals(site)) return PHARMACY_COOKIE;
        if (EXAM.equals(site)) return EXAM_COOKIE;
        throw new BizException(ErrorCode.INVALID, "不支持的登录端");
    }

    /**
     * AUTH-02 登录：用户名/密码由余组校验，返回余组 token 与账号信息；医生/药师再经 COM-09 换 doctorId。
     */
    public SiteAuthDtos.LoginResult login(String site, SiteAuthDtos.LoginRequest request) {
        requireSite(site);
        if (request == null || request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isEmpty()) {
            throw new BizException(ErrorCode.INVALID, "请输入登录名和密码");
        }
        YuAuthClient.Login login = yuAuth.login(request.username().strip(), request.password());
        if (login.token() == null || login.token().isBlank()
                || login.userId() == null || login.userId().isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组统一身份返回不完整");
        }
        List<String> roles = login.roles() == null ? List.of() : login.roles();
        requireSiteRole(site, roles);
        SiteAuthDtos.AccountView account = accountView(site, login.userId(), login.username(),
                login.realName(), roles);
        return new SiteAuthDtos.LoginResult(login.token(), account);
    }

    /**
     * AUTH-04 实时校验余组令牌。过期、停用、跨端角色不符合等都不算登录态。
     */
    public SiteAuthDtos.AccountView session(String site, String rawToken) {
        if (!isSupportedSite(site) || rawToken == null || rawToken.isBlank()) {
            return null;
        }
        try {
            YuAuthClient.Account account = yuAuth.me("Bearer " + rawToken);
            if (account.userId() == null || account.userId().isBlank()) return null;
            List<String> roles = account.roles() == null ? List.of() : account.roles();
            if (!allowedForSite(site, roles)) return null;
            return accountView(site, account.userId(), account.username(), account.realName(), roles);
        } catch (BizException e) {
            if (e.errorCode() == ErrorCode.UNAUTHORIZED || e.errorCode() == ErrorCode.FORBIDDEN
                    || e.errorCode() == ErrorCode.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    /** AUTH-03 退出余组统一账号，令牌由余组吊销。 */
    public void logout(String site, String rawToken) {
        if (!isSupportedSite(site) || rawToken == null || rawToken.isBlank()) return;
        yuAuth.logout("Bearer " + rawToken);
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
                            : "当前余组账号没有检查检验医生或管理员岗位权限");
        }
    }

    private static boolean allowedForSite(String site, List<String> roles) {
        if (PHARMACY.equals(site)) return roles.contains(ROLE_PHARMACIST);
        if (EXAM.equals(site)) return roles.contains(ROLE_EXAM_DOCTOR) || roles.contains(ROLE_ADMIN);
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

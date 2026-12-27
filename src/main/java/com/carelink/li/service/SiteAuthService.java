package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.entity.ExamDoctor;
import com.carelink.li.entity.Pharmacist;
import com.carelink.li.entity.SiteAccount;
import com.carelink.li.entity.SiteAccountSession;
import com.carelink.li.mapper.ExamDoctorMapper;
import com.carelink.li.mapper.PharmacistMapper;
import com.carelink.li.mapper.SiteAccountMapper;
import com.carelink.li.mapper.SiteAccountSessionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 工作站账号与会话（李组本地账号层）。
 * <p>对齐三组联合契约的职工账号口径：公开端没有职工自助注册；职工账号、角色和绑定关系由管理员创建，
 * 职工只能用自己的账号登录。登录成功后接口仍须校验角色、在岗状态和入参与登录人的一致性。</p>
 * <p>本层暂不等同余组统一身份（USER-03/USER-08、COM-09）：正式联调时应替换为余组 token 与 userId→doctorId 映射。</p>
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
    private static final Duration SESSION_TTL = Duration.ofHours(12);
    private static final SecureRandom TOKEN_RANDOM = new SecureRandom();
    private static final Logger log = LoggerFactory.getLogger(SiteAuthService.class);

    private final SiteAccountMapper accountMapper;
    private final SiteAccountSessionMapper sessionMapper;
    private final PharmacistMapper pharmacistMapper;
    private final ExamDoctorMapper examDoctorMapper;

    public SiteAuthService(SiteAccountMapper accountMapper, SiteAccountSessionMapper sessionMapper,
                           PharmacistMapper pharmacistMapper, ExamDoctorMapper examDoctorMapper) {
        this.accountMapper = accountMapper;
        this.sessionMapper = sessionMapper;
        this.pharmacistMapper = pharmacistMapper;
        this.examDoctorMapper = examDoctorMapper;
    }

    public static String cookieName(String site) {
        if (PHARMACY.equals(site)) return PHARMACY_COOKIE;
        if (EXAM.equals(site)) return EXAM_COOKIE;
        throw new BizException(ErrorCode.INVALID, "不支持的登录端");
    }

    @Transactional
    public SiteAuthDtos.LoginResult login(String site, SiteAuthDtos.LoginRequest request) {
        requireSite(site);
        if (request == null) throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        String username = normalizeUsername(request.username());
        SiteAccount account = findAccount(site, username);
        if (account == null || !Boolean.TRUE.equals(account.getEnabled())
                || !SitePasswordHasher.verify(request.password(), account.getPasswordHash())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        requireRoleAllowedForSite(site, account.getRoleCode());
        Instant now = Instant.now();
        if (!ROLE_ADMIN.equals(account.getRoleCode())) {
            long departmentId = requireActiveStaff(site, account.getDoctorId());
            if (!Long.valueOf(departmentId).equals(account.getDepartmentId())) {
                account.setDepartmentId(departmentId);
                account.setUpdatedAt(now);
                accountMapper.updateById(account);
            }
        }
        // 清理该账号已经过期的会话，避免失效令牌长期堆积。
        sessionMapper.delete(Wrappers.<SiteAccountSession>lambdaQuery()
                .eq(SiteAccountSession::getAccountId, account.getId())
                .lt(SiteAccountSession::getExpiresAt, now));
        String token = newToken();
        SiteAccountSession session = new SiteAccountSession();
        session.setId(IdWorker.getId());
        session.setTokenHash(sha256(token));
        session.setAccountId(account.getId());
        session.setSite(site);
        session.setExpiresAt(now.plus(SESSION_TTL));
        session.setCreatedAt(now);
        sessionMapper.insert(session);
        return new SiteAuthDtos.LoginResult(token, view(account));
    }

    /** 返回 null 表示没有有效登录态；过期、禁用、角色与站点不符或跨端令牌都按未登录处理。 */
    public SiteAuthDtos.AccountView session(String site, String rawToken) {
        if (!isSupportedSite(site) || rawToken == null || rawToken.isBlank()) {
            return null;
        }
        SiteAccount account = accountForToken(site, rawToken);
        return account == null ? null : view(account);
    }

    public void logout(String site, String rawToken) {
        if (!isSupportedSite(site) || rawToken == null || rawToken.isBlank()) {
            return;
        }
        sessionMapper.delete(Wrappers.<SiteAccountSession>lambdaQuery()
                .eq(SiteAccountSession::getSite, site)
                .eq(SiteAccountSession::getTokenHash, sha256(rawToken)));
    }

    /**
     * 检查检验工作站请求使用：仅接受 EXAM 的本地工作站会话令牌，药房会话不通用。
     * 具体业务角色由调用方（ExamWorkstationClient）继续校验。
     */
    public SiteAuthDtos.AccountView examAccountFromAuthorization(String authorization) {
        String token = extractBearer(authorization);
        return token == null ? null : session(EXAM, token);
    }

    // ------------------------------------------------------------------ 管理员维护职工账号

    @Transactional
    public SiteAuthDtos.AccountView createAccount(SiteAuthDtos.AccountView actor,
                                                  SiteAuthDtos.CreateAccountRequest request) {
        requireAdmin(actor);
        if (request == null) throw new BizException(ErrorCode.INVALID, "账号信息不能为空");
        String site = normalizeSite(request.site());
        String roleCode = normalizeRole(request.roleCode());
        String username = normalizeUsername(request.username());
        validateUsername(username);
        validatePassword(request.password());
        String displayName = requireDisplayName(request.displayName());

        Long doctorId = null;
        Long departmentId = null;
        if (ROLE_ADMIN.equals(roleCode)) {
            if (!EXAM.equals(site)) {
                throw new BizException(ErrorCode.INVALID, "管理员账号只能在检查检验端（EXAM）创建");
            }
            if (hasText(request.doctorId())) {
                throw new BizException(ErrorCode.INVALID, "管理员账号不绑定医生档案");
            }
        } else if (ROLE_PHARMACIST.equals(roleCode)) {
            if (!PHARMACY.equals(site)) {
                throw new BizException(ErrorCode.INVALID, "药师账号只能属于药房端（PHARMACY）");
            }
            doctorId = requireDoctorId(request.doctorId(), "药师 ID");
            departmentId = requireActiveStaff(PHARMACY, doctorId);
        } else if (ROLE_EXAM_DOCTOR.equals(roleCode)) {
            if (!EXAM.equals(site)) {
                throw new BizException(ErrorCode.INVALID, "检查检验医生账号只能属于检查检验端（EXAM）");
            }
            doctorId = requireDoctorId(request.doctorId(), "检查检验医生 ID");
            departmentId = requireActiveStaff(EXAM, doctorId);
        }

        if (findAccount(site, username) != null) {
            throw new BizException(ErrorCode.CONFLICT, "该登录名已存在，请更换登录名");
        }
        Instant now = Instant.now();
        SiteAccount account = new SiteAccount();
        account.setId(IdWorker.getId());
        account.setSite(site);
        account.setUsername(username);
        account.setPasswordHash(SitePasswordHasher.hash(request.password()));
        account.setDisplayName(displayName);
        account.setDoctorId(doctorId);
        account.setDepartmentId(departmentId);
        account.setRoleCode(roleCode);
        account.setEnabled(Boolean.TRUE);
        account.setCreatedAt(now);
        account.setUpdatedAt(now);
        try {
            accountMapper.insert(account);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.CONFLICT, "该登录名已存在，请更换登录名");
        }
        return view(account);
    }

    /** 管理员查看全部职工账号（可按站点、角色、启用状态筛选）。 */
    public List<SiteAuthDtos.AccountView> listAccounts(SiteAuthDtos.AccountView actor, String site,
                                                       String roleCode, Boolean enabled) {
        requireAdmin(actor);
        String normalizedSite = hasText(site) ? normalizeSite(site) : null;
        String normalizedRole = hasText(roleCode) ? normalizeRole(roleCode) : null;
        var query = Wrappers.<SiteAccount>lambdaQuery()
                .orderByAsc(SiteAccount::getSite)
                .orderByAsc(SiteAccount::getRoleCode)
                .orderByAsc(SiteAccount::getUsername);
        if (normalizedSite != null) query.eq(SiteAccount::getSite, normalizedSite);
        if (normalizedRole != null) query.eq(SiteAccount::getRoleCode, normalizedRole);
        if (enabled != null) query.eq(SiteAccount::getEnabled, enabled);
        return accountMapper.selectList(query).stream().map(SiteAuthService::view).toList();
    }

    /** 启用/停用账号；停用立即删除该账号全部会话。不能停用自己或最后一个管理员。 */
    @Transactional
    public SiteAuthDtos.AccountView setEnabled(SiteAuthDtos.AccountView actor, String accountId,
                                               SiteAuthDtos.AccountStatusRequest request) {
        requireAdmin(actor);
        if (request == null || request.enabled() == null) {
            throw new BizException(ErrorCode.INVALID, "enabled 不能为空");
        }
        SiteAccount account = requireAccount(accountId);
        boolean enabled = request.enabled();
        if (!enabled) {
            if (actor.accountId() != null && actor.accountId().equals(String.valueOf(account.getId()))) {
                throw new BizException(ErrorCode.CONFLICT, "不能停用当前登录账号");
            }
            if (ROLE_ADMIN.equals(account.getRoleCode()) && Boolean.TRUE.equals(account.getEnabled())) {
                Long enabledAdmins = accountMapper.selectCount(Wrappers.<SiteAccount>lambdaQuery()
                        .eq(SiteAccount::getRoleCode, ROLE_ADMIN)
                        .eq(SiteAccount::getEnabled, Boolean.TRUE));
                if (enabledAdmins == null || enabledAdmins <= 1) {
                    throw new BizException(ErrorCode.CONFLICT, "不能停用最后一个管理员账号");
                }
            }
        }
        if (!Boolean.valueOf(enabled).equals(account.getEnabled())) {
            account.setEnabled(enabled);
            account.setUpdatedAt(Instant.now());
            accountMapper.updateById(account);
        }
        if (!enabled) {
            deleteSessions(account.getId());
        }
        return view(account);
    }

    /** 管理员重置职工密码；原登录全部失效。 */
    @Transactional
    public SiteAuthDtos.AccountView resetPassword(SiteAuthDtos.AccountView actor, String accountId,
                                                  SiteAuthDtos.PasswordResetRequest request) {
        requireAdmin(actor);
        if (request == null) throw new BizException(ErrorCode.INVALID, "新密码不能为空");
        validatePassword(request.newPassword());
        SiteAccount account = requireAccount(accountId);
        account.setPasswordHash(SitePasswordHasher.hash(request.newPassword()));
        account.setUpdatedAt(Instant.now());
        accountMapper.updateById(account);
        deleteSessions(account.getId());
        return view(account);
    }

    /**
     * 首次部署时由环境变量提供唯一管理员凭据并自动创建。已有同名账号时绝不覆盖密码。
     * 不是前台注册接口：错误配置直接使启动失败，避免无声地没有管理员。
     */
    public void ensureBootstrapAdmin(String username, String password, String displayName) {
        boolean noUsername = !hasText(username);
        boolean noPassword = password == null || password.isBlank();
        if (noUsername && noPassword) return;
        if (noUsername || noPassword) {
            throw new IllegalStateException("CARELINK_SITE_ADMIN_USERNAME 与 CARELINK_SITE_ADMIN_PASSWORD 必须同时配置");
        }
        String name = normalizeUsername(username);
        validateUsername(name);
        validatePassword(password);
        String display = hasText(displayName) ? displayName.strip() : "系统管理员";
        if (display.length() > 32) {
            throw new IllegalStateException("CARELINK_SITE_ADMIN_DISPLAY_NAME 最多 32 个字");
        }
        SiteAccount existing = findAccount(EXAM, name);
        if (existing != null) {
            if (!ROLE_ADMIN.equals(existing.getRoleCode())) {
                log.warn("bootstrap admin username is already used by a non-admin account: {}", name);
            }
            return;
        }
        Instant now = Instant.now();
        SiteAccount account = new SiteAccount();
        account.setId(IdWorker.getId());
        account.setSite(EXAM);
        account.setUsername(name);
        account.setPasswordHash(SitePasswordHasher.hash(password));
        account.setDisplayName(display);
        account.setDoctorId(null);
        account.setDepartmentId(null);
        account.setRoleCode(ROLE_ADMIN);
        account.setEnabled(Boolean.TRUE);
        account.setCreatedAt(now);
        account.setUpdatedAt(now);
        accountMapper.insert(account);
        log.info("bootstrap ADMIN workstation account created: {}", name);
    }

    // ------------------------------------------------------------------ helpers

    private SiteAccount accountForToken(String site, String rawToken) {
        SiteAccountSession session = sessionMapper.selectOne(Wrappers.<SiteAccountSession>lambdaQuery()
                .eq(SiteAccountSession::getSite, site)
                .eq(SiteAccountSession::getTokenHash, sha256(rawToken))
                .gt(SiteAccountSession::getExpiresAt, Instant.now())
                .last("LIMIT 1"));
        if (session == null) {
            return null;
        }
        SiteAccount account = accountMapper.selectById(session.getAccountId());
        if (account == null || !Boolean.TRUE.equals(account.getEnabled()) || !site.equals(account.getSite())) {
            return null;
        }
        if (!isRoleAllowedForSite(site, account.getRoleCode())) {
            return null;
        }
        return account;
    }

    private SiteAccount findAccount(String site, String username) {
        return accountMapper.selectOne(Wrappers.<SiteAccount>lambdaQuery()
                .eq(SiteAccount::getSite, site)
                .eq(SiteAccount::getUsername, username)
                .last("LIMIT 1"));
    }

    private SiteAccount requireAccount(String accountId) {
        if (!hasText(accountId) || !accountId.matches("[1-9][0-9]{0,18}")) {
            throw new BizException(ErrorCode.INVALID, "账号 ID 无效");
        }
        long id;
        try {
            id = Long.parseLong(accountId);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID, "账号 ID 无效");
        }
        SiteAccount account = accountMapper.selectById(id);
        if (account == null) throw new BizException(ErrorCode.NOT_FOUND, "账号不存在");
        return account;
    }

    private void deleteSessions(Long accountId) {
        if (accountId == null) return;
        sessionMapper.delete(Wrappers.<SiteAccountSession>lambdaQuery()
                .eq(SiteAccountSession::getAccountId, accountId));
    }

    private long requireActiveStaff(String site, Long doctorId) {
        if (doctorId == null) throw new BizException(ErrorCode.INVALID, "临床岗位账号必须绑定在岗人员档案");
        if (PHARMACY.equals(site)) {
            Pharmacist pharmacist = pharmacistMapper.selectOne(Wrappers.<Pharmacist>lambdaQuery()
                    .eq(Pharmacist::getDoctorId, doctorId)
                    .last("LIMIT 1"));
            if (pharmacist == null) {
                throw new BizException(ErrorCode.INVALID, "未找到可绑定的药师档案");
            }
            if (!Boolean.TRUE.equals(pharmacist.getOnDuty())) {
                throw new BizException(ErrorCode.FORBIDDEN, "该药师当前未在岗，不能创建账号");
            }
            if (pharmacist.getDepartmentId() == null) {
                throw new BizException(ErrorCode.UNPROCESSABLE, "药师档案缺少所属科室");
            }
            return pharmacist.getDepartmentId();
        }
        ExamDoctor doctor = examDoctorMapper.selectOne(Wrappers.<ExamDoctor>lambdaQuery()
                .eq(ExamDoctor::getDoctorId, doctorId)
                .last("LIMIT 1"));
        if (doctor == null) {
            throw new BizException(ErrorCode.INVALID, "未找到可绑定的检查检验医生档案");
        }
        if (!Boolean.TRUE.equals(doctor.getOnDuty())) {
            throw new BizException(ErrorCode.FORBIDDEN, "该检查检验医生当前未在岗，不能创建账号");
        }
        if (doctor.getDepartmentId() == null) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "检查检验医生档案缺少所属科室");
        }
        return doctor.getDepartmentId();
    }

    /** 管理员操作校验；控制器/拦截器之外再守一道（例如服务被直接调用）。 */
    private static void requireAdmin(SiteAuthDtos.AccountView actor) {
        if (actor == null || actor.roles() == null || !actor.roles().contains(ROLE_ADMIN)) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅管理员可以管理职工账号");
        }
    }

    /**
     * 业务入参里自报的药师/检查医生 ID 必须等于当前登录账号绑定的 doctorId。
     * actor 为空只出现在非站点端口的单元测试上下文，生产站点请求由 SiteApiAuthInterceptor 注入。
     */
    public static void requireSubmittedDoctor(SiteAuthDtos.AccountView actor, String submittedDoctorId) {
        if (actor == null) return;
        long claimed = PharmacistQualificationService.parseDoctorId(submittedDoctorId);
        if (actor.doctorId() == null || !actor.doctorId().equals(String.valueOf(claimed))) {
            throw new BizException(ErrorCode.FORBIDDEN, "提交的人员 ID 与当前登录账号不一致");
        }
    }

    private static boolean isRoleAllowedForSite(String site, String roleCode) {
        if (ROLE_PHARMACIST.equals(roleCode)) return PHARMACY.equals(site);
        if (ROLE_EXAM_DOCTOR.equals(roleCode)) return EXAM.equals(site);
        if (ROLE_ADMIN.equals(roleCode)) return EXAM.equals(site);
        return false;
    }

    private static void requireRoleAllowedForSite(String site, String roleCode) {
        if (!isRoleAllowedForSite(site, roleCode)) {
            throw new BizException(ErrorCode.FORBIDDEN, "账号角色配置无效，请联系管理员");
        }
    }

    private static Long requireDoctorId(String raw, String label) {
        if (!hasText(raw)) throw new BizException(ErrorCode.INVALID, label + "不能为空");
        long id = PharmacistQualificationService.parseDoctorId(raw);
        return id;
    }

    private static String normalizeSite(String raw) {
        String site = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if (!isSupportedSite(site)) throw new BizException(ErrorCode.INVALID, "不支持的站点");
        return site;
    }

    private static String normalizeRole(String raw) {
        String role = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if (!ROLES.contains(role)) throw new BizException(ErrorCode.INVALID, "不支持的角色");
        return role;
    }

    private static String requireDisplayName(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.length() > 32) {
            throw new BizException(ErrorCode.INVALID, "显示名称不能为空且不能超过 32 个字");
        }
        return value;
    }

    private static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.strip();
    }

    private static void validateUsername(String username) {
        if (!username.matches("[A-Za-z0-9_]{4,32}")) {
            throw new BizException(ErrorCode.INVALID, "登录名需为 4~32 位字母、数字或下划线");
        }
    }

    private static void validatePassword(String password) {
        if (password == null || !password.matches("(?=.*[A-Za-z])(?=.*[0-9])\\S{6,64}")) {
            throw new BizException(ErrorCode.INVALID, "密码需为 6~64 位，且同时包含字母和数字");
        }
    }

    private static void requireSite(String site) {
        if (!isSupportedSite(site)) {
            throw new BizException(ErrorCode.INVALID, "不支持的登录端");
        }
    }

    private static boolean isSupportedSite(String site) {
        return PHARMACY.equals(site) || EXAM.equals(site);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static SiteAuthDtos.AccountView view(SiteAccount account) {
        String role = account.getRoleCode();
        return new SiteAuthDtos.AccountView(
                String.valueOf(account.getId()), account.getSite(), account.getUsername(), account.getDisplayName(),
                account.getDoctorId() == null ? null : String.valueOf(account.getDoctorId()),
                account.getDepartmentId() == null ? null : String.valueOf(account.getDepartmentId()),
                role == null ? List.of() : List.of(role),
                Boolean.TRUE.equals(account.getEnabled()));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        TOKEN_RANDOM.nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("会话令牌摘要生成失败");
        }
    }

    private static String extractBearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        String token = authorization.substring(7).trim();
        return token.isEmpty() ? null : token;
    }
}

package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.SiteAuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 李组工作站业务 API 的登录与角色门槛。
 * <ul>
 *   <li>药房业务：必须登录 PHARMACY 本站，且角色为 PHARMACIST；</li>
 *   <li>检查检验业务：必须登录 EXAM 本站，且角色为 EXAM_DOCTOR；</li>
 *   <li>仪器档案管理与职工账号管理：必须为 ADMIN。</li>
 * </ul>
 * 仅登录/会话查询/退出 public；内部跨组接口（/internal/**）保持各自的服务身份校验。
 * 非站点端口（MockMvc 单元测试）不做判定，与 SiteBoundaryInterceptor 的测试口径一致。
 */
public final class SiteApiAuthInterceptor implements HandlerInterceptor {

    public static final String ACCOUNT_ATTRIBUTE = "carelink.siteAccount";

    private final SiteAuthService authService;
    private final SitePortConfiguration ports;

    public SiteApiAuthInterceptor(SiteAuthService authService, SitePortConfiguration ports) {
        this.authService = authService;
        this.ports = ports;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String requiredRole = requiredRole(applicationPath(request));
        if (requiredRole == null) return true;
        String site = ports.siteForPort(request.getLocalPort());
        if (site == null) return true;

        String token = bearer(request);
        if (token == null) token = cookie(request, SiteAuthService.cookieName(site));
        SiteAuthDtos.AccountView account = token == null ? null : authService.session(site, token);
        if (account == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录本站工作站账号");
        }
        if (requiredRole.isEmpty()) {
            if (account.roles() == null || account.roles().isEmpty()) {
                throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有可用角色");
            }
        } else if (account.roles() == null || !account.roles().contains(requiredRole)) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有访问该功能的权限");
        }
        request.setAttribute(ACCOUNT_ATTRIBUTE, account);
        return true;
    }

    static String requiredRole(String path) {
        if (!path.startsWith("/api/li/v1/")) return null;
        if (path.startsWith("/api/li/v1/site-auth/")) return null;
        if (path.startsWith("/api/li/v1/admin/site-accounts")) return SiteAuthService.ROLE_ADMIN;
        if (path.startsWith("/api/li/v1/admin/medical-equipments")) return SiteAuthService.ROLE_ADMIN;
        if (path.startsWith("/api/li/v1/pharmacy-")) return SiteAuthService.ROLE_PHARMACIST;
        if (path.startsWith("/api/li/v1/exam-")) return SiteAuthService.ROLE_EXAM_DOCTOR;
        if (path.startsWith("/api/li/v1/exam-results")) return SiteAuthService.ROLE_EXAM_DOCTOR;
        if (path.startsWith("/api/li/v1/medical-equipments")) return SiteAuthService.ROLE_EXAM_DOCTOR;
        // 其他 /api/li/v1/** 至少要求已登录的本站职工账号，默认关闭匿名访问。
        return "";
    }

    private static String bearer(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        String token = authorization.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static String applicationPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (uri == null || uri.isEmpty()) return "/";
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        return uri.isEmpty() ? "/" : uri;
    }
}

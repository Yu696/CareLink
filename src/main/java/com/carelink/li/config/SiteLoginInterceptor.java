package com.carelink.li.config;

import com.carelink.li.service.SiteAuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * 工作站页面入口登录门槛：未登录访问页面时跳转到本功能端登录页。
 * 业务接口保留各自原有鉴权/调用规则，本拦截器只负责页面入口。
 */
public final class SiteLoginInterceptor implements HandlerInterceptor {

    private final SiteAuthService authService;
    private final SitePortConfiguration ports;

    public SiteLoginInterceptor(SiteAuthService authService, SitePortConfiguration ports) {
        this.authService = authService;
        this.ports = ports;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String site = ports.siteForPort(request.getLocalPort());
        if (site == null) {
            return true;
        }
        String path = applicationPath(request);
        if (isPublic(path) || !requiresLogin(site, path)) {
            return true;
        }
        String token = cookieValue(request, SiteAuthService.cookieName(site));
        if (token != null && authService.session(site, token) != null) {
            return true;
        }
        String context = request.getContextPath();
        String login = SiteAuthService.PHARMACY.equals(site) ? "/pharmacy/login.html" : "/exam/login.html";
        response.sendRedirect((context == null ? "" : context) + login);
        return false;
    }

    private static boolean isPublic(String path) {
        return "/health".equals(path) || "/error".equals(path) || "/favicon.ico".equals(path)
                || path.startsWith("/li/assets/") || path.startsWith("/api/li/v1/site-auth/");
    }

    private static boolean requiresLogin(String site, String path) {
        if (SiteAuthService.PHARMACY.equals(site)) {
            if (!path.startsWith("/pharmacy/")) return false;
            return !path.equals("/pharmacy/login.html");
        }
        if (!path.startsWith("/exam/") && !path.startsWith("/equipment/")) {
            return false;
        }
        return !path.equals("/exam/login.html");
    }

    private static String cookieValue(HttpServletRequest request, String name) {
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

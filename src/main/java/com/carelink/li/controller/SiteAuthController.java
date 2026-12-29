package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.config.SitePortConfiguration;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.SiteAuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * 两个功能端的工作站统一登录接收：一次性码换码、会话查询、退出均转调余组内部身份接口。
 * 端由监听端口决定；本组会话 ID 按端隔离，余组工作台 token 只保存在本组后端。
 * 李组不再接收账号密码，也不创建职工账号或提供注册。
 */
@RestController
@RequestMapping("/api/li/v1/site-auth")
public class SiteAuthController {

    private final SiteAuthService service;
    private final SitePortConfiguration ports;

    public SiteAuthController(SiteAuthService service, SitePortConfiguration ports) {
        this.service = service;
        this.ports = ports;
    }

    /** 登录页/工作站只读取余组登录页地址与本站 target；不含任何凭据。 */
    @GetMapping("/config")
    public Result<SiteAuthDtos.SiteConfig> config(HttpServletRequest httpRequest) {
        String site = siteOf(httpRequest);
        return Result.ok(new SiteAuthDtos.SiteConfig(site, SiteAuthService.targetForSite(site),
                service.loginUrl()));
    }

    /**
     * 接收页把地址栏中的一次性 code POST 到本站后端。只接收 code，target 由端口与余组返回的
     * user.target 决定，不采信地址栏中的 target。
     */
    @PostMapping("/sso/exchange")
    public Result<SiteAuthDtos.AccountView> exchange(
            @RequestBody(required = false) SiteAuthDtos.ExchangeRequest request,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        String site = siteOf(httpRequest);
        SiteAuthService.IssuedSession issued = service.exchange(site, request);
        long maxAgeSeconds = Math.max(0, Duration.between(Instant.now(), issued.expiresAt()).getSeconds());
        writeCookie(httpRequest, httpResponse, site, issued.sessionId(), maxAgeSeconds);
        return Result.ok(issued.account());
    }

    @PostMapping("/logout")
    public Result<Boolean> logout(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        String site = siteOf(httpRequest);
        String sessionId = bearerOrCookie(httpRequest, site);
        service.logout(site, sessionId);
        writeCookie(httpRequest, httpResponse, site, "", 0);
        return Result.ok(Boolean.TRUE);
    }

    @GetMapping("/session")
    public Result<SiteAuthDtos.AccountView> session(HttpServletRequest httpRequest) {
        String site = siteOf(httpRequest);
        String sessionId = bearerOrCookie(httpRequest, site);
        return Result.ok(service.session(site, sessionId));
    }

    private String siteOf(HttpServletRequest request) {
        String site = ports.siteForPort(request.getLocalPort());
        if (site == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "当前端口没有工作站登录入口");
        }
        return site;
    }

    /**
     * Cookie 中是李组生成的随机会话 ID（不是余组工作台 token/JWT）。前端部分接口仍从该 Cookie
     * 读取会话 ID 并放入 Authorization 以便兼容既有调用链；余组 token 始终不离开本后端。
     */
    private static void writeCookie(HttpServletRequest request, HttpServletResponse response,
                                    String site, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(SiteAuthService.cookieName(site), value)
                .path("/")
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .httpOnly(false)
                .sameSite("Lax")
                .secure(isSecure(request))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static boolean isSecure(HttpServletRequest request) {
        if (request.isSecure()) return true;
        String forwarded = request.getHeader("X-Forwarded-Proto");
        return forwarded != null && forwarded.toLowerCase(Locale.ROOT).startsWith("https");
    }

    private static String bearerOrCookie(HttpServletRequest request, String site) {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            String token = authorization.substring(7).trim();
            if (!token.isEmpty()) return token;
        }
        return cookieValue(request, SiteAuthService.cookieName(site));
    }

    private static String cookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }
}

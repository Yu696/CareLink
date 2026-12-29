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

/**
 * 两个功能端各自的工作站登录：登录、登录态查询、退出均转调余组统一身份 AUTH-02/04/03。
 * 端由监听端口决定；账号和会话只能用于本端。李组不创建职工账号，也不提供注册。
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

    @PostMapping("/login")
    public Result<SiteAuthDtos.LoginResult> login(@RequestBody SiteAuthDtos.LoginRequest request,
                                                  HttpServletRequest httpRequest,
                                                  HttpServletResponse httpResponse) {
        String site = siteOf(httpRequest);
        SiteAuthDtos.LoginResult result = service.login(site, request);
        ResponseCookie cookie = ResponseCookie.from(SiteAuthService.cookieName(site), result.token())
                .path("/")
                .maxAge(Duration.ofHours(12))
                .httpOnly(false)
                .sameSite("Lax")
                .secure(httpRequest.isSecure())
                .build();
        httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return Result.ok(result);
    }

    @PostMapping("/logout")
    public Result<Boolean> logout(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        String site = siteOf(httpRequest);
        String token = bearerOrCookie(httpRequest, site);
        service.logout(site, token);
        ResponseCookie cookie = ResponseCookie.from(SiteAuthService.cookieName(site), "")
                .path("/")
                .maxAge(Duration.ZERO)
                .httpOnly(false)
                .sameSite("Lax")
                .secure(httpRequest.isSecure())
                .build();
        httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return Result.ok(Boolean.TRUE);
    }

    @GetMapping("/session")
    public Result<SiteAuthDtos.AccountView> session(HttpServletRequest httpRequest) {
        String site = siteOf(httpRequest);
        String token = bearerOrCookie(httpRequest, site);
        return Result.ok(service.session(site, token));
    }

    private String siteOf(HttpServletRequest request) {
        String site = ports.siteForPort(request.getLocalPort());
        if (site == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "当前端口没有工作站登录入口");
        }
        return site;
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

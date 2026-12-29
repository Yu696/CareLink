package com.carelink.li.config;

import com.carelink.li.service.ExamTriageAuth;
import com.carelink.li.service.SiteAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.WebUtils;

import java.io.IOException;

/** 在原有登录和端口校验之后选择默认工作台，不改变统一登录接口和药房路径。 */
@Configuration(proxyBeanMethods = false)
public class ExamDeskRouting implements WebMvcConfigurer, HandlerInterceptor {
    private final SiteAuthService auth;
    private final ExamTriageAuth scope;

    public ExamDeskRouting(SiteAuthService auth, ExamTriageAuth scope) {
        this.auth = auth;
        this.scope = scope;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/exam/index.html", "/equipment/index.html",
                "/exam/desk.html").order(25);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        var cookie = WebUtils.getCookie(request, SiteAuthService.EXAM_COOKIE);
        if (cookie == null) return true;
        var user = auth.session(SiteAuthService.EXAM, cookie.getValue());
        boolean all = user != null && user.roles() != null && user.roles().contains(SiteAuthService.ROLE_EXAM_DOCTOR)
                && user.doctorId() != null && scope.all(com.carelink.li.dto.ExamLine.id(user.doctorId()));
        boolean desk = request.getRequestURI().endsWith("/desk.html");
        response.setHeader("Cache-Control", "no-store");
        if (desk && !all) {
            response.sendError(403);
            return false;
        }
        if (all && !desk && !"1".equals(request.getParameter("department"))) {
            response.sendRedirect(request.getContextPath() + "/exam/desk.html");
            return false;
        }
        return true;
    }
}

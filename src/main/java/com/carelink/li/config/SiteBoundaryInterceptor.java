package com.carelink.li.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.List;

/**
 * 按监听端口划分两个独立站点：
 * 主端口（默认 8081）只属于药房发药系统；检查检验端口（默认 8082）只属于检查检验系统。
 * 两个站点共享健康检查、静态基础资源和受服务凭据保护的 /internal/li/v1/**；
 * 浏览器页面入口、业务导航和 /api/li/v1/** 业务接口仍按端口隔离。
 */
public final class SiteBoundaryInterceptor implements HandlerInterceptor {

    private static final String PAGE_VERSION = "20261230e";

    private static final List<String> PHARMACY_ROOTS = List.of("/pharmacy");
    private static final List<String> PHARMACY_PREFIXES = List.of("/api/li/v1/pharmacy-");
    private static final List<String> PHARMACY_API_ROOTS = List.of("/internal/li/v1/drugs");

    private static final List<String> EXAM_ROOTS = List.of("/exam", "/equipment");
    private static final List<String> EXAM_PREFIXES = List.of(
            "/api/li/v1/exam-", "/internal/li/v1/exam-");
    private static final List<String> EXAM_API_ROOTS = List.of(
            "/api/li/v1/admin/medical-equipments",
            "/api/li/v1/medical-equipments",
            "/internal/li/v1/lis-results",
            "/internal/li/v1/medical-technologies",
            "/internal/li/v1/medical-equipments");

    private final int pharmacyPort;
    private final int examPort;

    public SiteBoundaryInterceptor(int pharmacyPort, int examPort) {
        this.pharmacyPort = pharmacyPort;
        this.examPort = examPort;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String path = applicationPath(request);
        int localPort = request.getLocalPort();
        if (localPort == pharmacyPort) {
            return allowOrRedirect(request, response, path, true);
        }
        if (localPort == examPort) {
            return allowOrRedirect(request, response, path, false);
        }
        // 测试环境（MockMvc）或非预期端口不参与站点边界判定。
        return true;
    }

    private boolean allowOrRedirect(HttpServletRequest request, HttpServletResponse response, String path,
                                    boolean pharmacyPortRequest) throws IOException {
        // 跨组内部接口由 X-Service-Token 保护，并非浏览器页面/业务接口；沈组只有一个李组基地址，
        // 因此两个端口都必须能到达 /internal/li/v1/**，否则同一入口会有一部分路径 404。
        if (path.equals("/internal/li/v1") || path.startsWith("/internal/li/v1/")) {
            return true;
        }
        String redirect = redirectTarget(path, pharmacyPortRequest);
        if (redirect != null && isRead(request)) {
            String context = request.getContextPath();
            response.sendRedirect((context == null ? "" : context) + redirect + "?v=" + PAGE_VERSION);
            return false;
        }
        if (pharmacyPortRequest) {
            if (isOwnedByPharmacy(path)) {
                return true;
            }
            if (isOwnedByExam(path)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return false;
            }
        } else {
            if (isOwnedByExam(path)) {
                return true;
            }
            if (isOwnedByPharmacy(path)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return false;
            }
        }
        return true;
    }

    private static boolean isRead(HttpServletRequest request) {
        String method = request.getMethod();
        return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);
    }

    private static String redirectTarget(String path, boolean pharmacyPortRequest) {
        if (pharmacyPortRequest) {
            if (path.equals("/") || path.equals("/pharmacy") || path.equals("/pharmacy/")) {
                return "/pharmacy/index.html";
            }
        } else if (path.equals("/") || path.equals("/exam") || path.equals("/exam/")) {
            return "/exam/index.html";
        } else if (path.equals("/equipment") || path.equals("/equipment/")) {
            return "/equipment/index.html";
        }
        return null;
    }

    private static boolean isOwnedByPharmacy(String path) {
        return hasRoot(path, PHARMACY_ROOTS) || hasAnyRoot(path, PHARMACY_API_ROOTS)
                || hasAnyPrefix(path, PHARMACY_PREFIXES);
    }

    private static boolean isOwnedByExam(String path) {
        return hasRoot(path, EXAM_ROOTS) || hasAnyRoot(path, EXAM_API_ROOTS) || hasAnyPrefix(path, EXAM_PREFIXES);
    }

    private static boolean hasRoot(String path, List<String> roots) {
        for (String root : roots) {
            if (path.equals(root) || path.startsWith(root + "/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyRoot(String path, List<String> roots) {
        return hasRoot(path, roots);
    }

    private static boolean hasAnyPrefix(String path, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String applicationPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (uri == null || uri.isEmpty()) {
            return "/";
        }
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        return uri.isEmpty() ? "/" : uri;
    }
}

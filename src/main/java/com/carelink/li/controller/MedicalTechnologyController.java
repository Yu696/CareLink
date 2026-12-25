package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.dto.MedicalTechnologyPage;
import com.carelink.li.dto.MedicalTechnologyView;
import com.carelink.li.service.MedicalTechnologyService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/internal/li/v1/medical-technologies")
public class MedicalTechnologyController {
    private final MedicalTechnologyService service;
    private final String serviceToken;

    public MedicalTechnologyController(MedicalTechnologyService service,
            @Value("${CARELINK_CATALOG_SERVICE_TOKEN:}") String serviceToken) {
        this.service = service;
        this.serviceToken = serviceToken;
    }

    /** LI-CAT-01 按启用标志筛选，保留暂时不可开的项目。 */
    @GetMapping
    public Result<MedicalTechnologyPage> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(required = false) String techType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "true") boolean enabled,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireService(authorization);
        return Result.ok(service.list(techType, keyword, enabled, page, size));
    }

    /** LI-CAT-02 沈组提交申请时按 ID 重新取价和判断可开性。 */
    @GetMapping("/{medicalTechnologyId}")
    public Result<MedicalTechnologyView> get(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable long medicalTechnologyId) {
        requireService(authorization);
        return Result.ok(service.get(medicalTechnologyId));
    }

    // 仅限项目目录的服务凭据。未配置时拒绝访问，不能靠浏览器自报身份放行。
    private void requireService(String authorization) {
        if (serviceToken.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "项目目录服务凭据未配置");
        }
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),
                        authorization.substring(7).getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "服务身份验证失败");
        }
    }
}

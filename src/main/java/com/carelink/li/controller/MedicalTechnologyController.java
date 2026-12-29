package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.MedicalTechnologyPage;
import com.carelink.li.dto.MedicalTechnologyView;
import com.carelink.li.service.MedicalTechnologyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/li/v1/medical-technologies")
public class MedicalTechnologyController {
    private final MedicalTechnologyService service;
    private final InternalServiceAuth serviceAuth;

    public MedicalTechnologyController(MedicalTechnologyService service,
            InternalServiceAuth serviceAuth) {
        this.service = service;
        this.serviceAuth = serviceAuth;
    }

    /** LI-CAT-01 按启用标志筛选，保留暂时不可开的项目。 */
    @GetMapping
    public Result<MedicalTechnologyPage> list(
            @RequestHeader(value = InternalServiceAuth.HEADER, required = false) String serviceToken,
            @RequestParam(required = false) String techType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "true") boolean enabled,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        serviceAuth.require(serviceToken);
        return Result.ok(service.list(techType, keyword, enabled, page, size));
    }

    /** LI-CAT-02 沈组提交申请时按 ID 重新取价和判断可开性。 */
    @GetMapping("/{medicalTechnologyId}")
    public Result<MedicalTechnologyView> get(
            @RequestHeader(value = InternalServiceAuth.HEADER, required = false) String serviceToken,
            @PathVariable long medicalTechnologyId) {
        serviceAuth.require(serviceToken);
        return Result.ok(service.get(medicalTechnologyId));
    }
}

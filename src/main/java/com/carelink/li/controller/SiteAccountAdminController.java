package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.SiteAuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员维护职工工作站账号：创建、查看、启停、重置密码。
 * 仅站点端口的 ADMIN 会话可访问（SiteApiAuthInterceptor 已校验角色，服务内再校验一次）。
 */
@RestController
@RequestMapping("/api/li/v1/admin/site-accounts")
public class SiteAccountAdminController {

    private final SiteAuthService service;

    public SiteAccountAdminController(SiteAuthService service) {
        this.service = service;
    }

    @GetMapping
    public Result<List<SiteAuthDtos.AccountView>> list(
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestParam(required = false) String site,
            @RequestParam(required = false) String roleCode,
            @RequestParam(required = false) Boolean enabled) {
        return Result.ok(service.listAccounts(actor, site, roleCode, enabled));
    }

    @PostMapping
    public Result<SiteAuthDtos.AccountView> create(
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestBody SiteAuthDtos.CreateAccountRequest request) {
        return Result.ok(service.createAccount(actor, request));
    }

    @PatchMapping("/{accountId}/status")
    public Result<SiteAuthDtos.AccountView> status(
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @PathVariable String accountId,
            @RequestBody SiteAuthDtos.AccountStatusRequest request) {
        return Result.ok(service.setEnabled(actor, accountId, request));
    }

    @PutMapping("/{accountId}/password")
    public Result<SiteAuthDtos.AccountView> resetPassword(
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @PathVariable String accountId,
            @RequestBody SiteAuthDtos.PasswordResetRequest request) {
        return Result.ok(service.resetPassword(actor, accountId, request));
    }
}

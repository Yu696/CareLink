package com.carelink.li.config;

import com.carelink.li.service.SiteAuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 首次部署用环境变量创建唯一 ADMIN 工作站账号。
 * <p>职工自助注册已被移除；没有管理员时由部署方在受控环境变量中提供初始管理员凭据，
 * 应用启动后创建（已有同名账号不覆盖密码）。未配置时什么也不做。</p>
 */
@Component
public class SiteAdminBootstrap implements ApplicationRunner {

    private final SiteAuthService authService;
    private final String username;
    private final String password;
    private final String displayName;

    public SiteAdminBootstrap(SiteAuthService authService,
                              @Value("${carelink.site.bootstrap-admin.username:}") String username,
                              @Value("${carelink.site.bootstrap-admin.password:}") String password,
                              @Value("${carelink.site.bootstrap-admin.display-name:}") String displayName) {
        this.authService = authService;
        this.username = username;
        this.password = password;
        this.displayName = displayName;
    }

    @Override
    public void run(ApplicationArguments args) {
        authService.ensureBootstrapAdmin(username, password, displayName);
    }
}

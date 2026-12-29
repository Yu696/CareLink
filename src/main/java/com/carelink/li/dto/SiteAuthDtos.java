package com.carelink.li.dto;

import java.util.List;

/**
 * 工作站会话门面返回对象。账号、密码、角色由余组统一身份（AUTH-02/AUTH-04）校验；
 * 这里的 accountId 是余组 userId，doctorId 是余组 COM-09 的账号映射结果。
 */
public final class SiteAuthDtos {

    private SiteAuthDtos() {
    }

    public record LoginRequest(String username, String password) {
    }

    public record LoginResult(String token, AccountView account) {
    }

    public record AccountView(String accountId, String site, String username, String displayName,
                              String doctorId, String departmentId, List<String> roles, boolean enabled) {
    }
}

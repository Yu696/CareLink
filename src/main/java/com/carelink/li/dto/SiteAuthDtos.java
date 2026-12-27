package com.carelink.li.dto;

import java.util.List;

/**
 * 工作站账号接口对象（李组本地账号层）。
 * <p>职工账号只能由管理员创建，公开端不存在职工自助注册；职工只负责登录。</p>
 */
public final class SiteAuthDtos {

    private SiteAuthDtos() {
    }

    public record LoginRequest(String username, String password) {
    }

    /**
     * 登录返回：token 同时写入本站 HttpOnly=false 的同源 cookie，供浏览器工作站调用 Bearer 接口。
     */
    public record LoginResult(String token, AccountView account) {
    }

    public record AccountView(String accountId, String site, String username, String displayName,
                              String doctorId, String departmentId, List<String> roles, boolean enabled) {
    }

    /** 管理员创建职工账号：site + roleCode 决定绑定到哪类在岗档案。 */
    public record CreateAccountRequest(String site, String username, String password, String displayName,
                                       String roleCode, String doctorId) {
    }

    public record AccountStatusRequest(Boolean enabled) {
    }

    public record PasswordResetRequest(String newPassword) {
    }
}

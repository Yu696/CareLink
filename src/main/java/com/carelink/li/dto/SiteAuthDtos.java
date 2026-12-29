package com.carelink.li.dto;

import java.util.List;

/**
 * 工作站会话门面返回对象。账号、角色和岗位由余组统一身份内部接口校验；
 * 这里的 accountId 是余组 userId，doctorId 是余组 COM-09 的账号映射结果。
 */
public final class SiteAuthDtos {

    private SiteAuthDtos() {
    }

    /** 一次性跳转码换码请求。只放 code，不从请求体采信 target/角色。 */
    public record ExchangeRequest(String code) {
        @Override
        public String toString() {
            return "ExchangeRequest[redacted]";
        }
    }

    public record SiteConfig(String site, String target, String loginUrl) {
    }

    public record AccountView(String accountId, String site, String username, String displayName,
                              String doctorId, String departmentId, List<String> roles, boolean enabled) {
    }
}

package com.carelink.li.service;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 李组工作站会话：浏览器只持有本组随机会话 ID，余组工作台 token 只保存在本进程内。
 * <p>会话绑定功能端与余组会话期限；进程重启后本地会话自然失效，需要从余组统一登录重新获取跳转码。
 * 当前李组为单实例部署，不引入额外存储依赖。</p>
 */
@Component
public class SiteSessionStore {

    public record Session(String site, String workspaceToken, Instant expiresAt) {
        @Override
        public String toString() {
            return "Session[redacted]";
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<String, Session>();

    public String create(String site, String workspaceToken, Instant expiresAt) {
        if (site == null || workspaceToken == null || workspaceToken.isBlank() || expiresAt == null) {
            throw new IllegalArgumentException("会话参数不完整");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(sessionId, new Session(site, workspaceToken, expiresAt));
        evictExpired(Instant.now());
        return sessionId;
    }

    /** 无效、过期的会话返回 null；过期条目立即移除。 */
    public Session get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        Session session = sessions.get(sessionId);
        if (session == null) return null;
        if (!session.expiresAt().isAfter(Instant.now())) {
            sessions.remove(sessionId, session);
            return null;
        }
        return session;
    }

    public void remove(String sessionId, Session session) {
        if (sessionId != null && session != null) sessions.remove(sessionId, session);
    }

    /** 当前未过期的本地会话数（诊断/测试用，不含余组 token）。 */
    public int size() {
        evictExpired(Instant.now());
        return sessions.size();
    }

    private void evictExpired(Instant now) {
        sessions.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
    }
}

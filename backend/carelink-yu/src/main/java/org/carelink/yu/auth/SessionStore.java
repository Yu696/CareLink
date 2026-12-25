package org.carelink.yu.auth;

import java.time.Duration;

public interface SessionStore {
    void put(String sessionId, String credentialVersion, Duration ttl);
    String get(String sessionId);
    void remove(String sessionId);
}

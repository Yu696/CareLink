package com.carelink.li.service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 仅串行化同进程内相同业务键的操作。等待者进入后仍须复核权限、状态和持久幂等记录。
 * 不在持有数据库行锁时等待远程服务，也不替代接收方的跨实例幂等。
 */
final class ExamOperationLocks<K> {
    private static final class Entry {
        int users;
    }

    private final ConcurrentHashMap<K, Entry> entries = new ConcurrentHashMap<>();

    <T> T run(K key, Supplier<T> operation) {
        Entry entry = entries.compute(key, (k, current) -> {
            Entry value = current == null ? new Entry() : current;
            value.users++;
            return value;
        });
        try {
            synchronized (entry) {
                return operation.get();
            }
        } finally {
            entries.compute(key, (k, current) -> --current.users == 0 ? null : current);
        }
    }
}

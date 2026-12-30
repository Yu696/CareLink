package org.carelink.yu.registration.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 通知在事务提交后发送，失败不阻断主流程。 */
public final class AfterCommit {
    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {}

    public static void run(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe(task);
                }
            });
        } else {
            safe(task);
        }
    }

    private static void safe(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.warn("After-commit task failed: {}", e.getClass().getSimpleName());
        }
    }
}

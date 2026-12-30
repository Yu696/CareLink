package org.carelink.yu.registration.support;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.registration.mapper.RegistrationWaitlistMapper;
import org.carelink.yu.registration.service.RegistrationWaitlistService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每分钟扫描过期的候补预留，释放号源并顺延队首。 */
@Component
@Profile("!demo")
@RequiredArgsConstructor
public class WaitlistExpiryJob {
    private static final Logger log = LoggerFactory.getLogger(WaitlistExpiryJob.class);
    private static final int BATCH = 200;

    private final RegistrationWaitlistMapper waitlists;
    private final RegistrationWaitlistService waitlistService;

    @Scheduled(fixedDelayString = "${carelink.registration.waitlist-expiry-interval-ms:60000}",
            initialDelayString = "${carelink.registration.waitlist-expiry-initial-delay-ms:60000}")
    public void expireOverdue() {
        List<Long> overdue = waitlists.findOverdueNotifiedIds(LocalDateTime.now(ZoneOffset.UTC), BATCH);
        for (Long id : overdue) {
            try {
                waitlistService.expireOverdueById(id);
            } catch (RuntimeException e) {
                log.warn("Expire waitlist {} failed: {}", id, e.getClass().getSimpleName());
            }
        }
    }
}

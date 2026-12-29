package com.carelink.li.config;

import com.carelink.li.service.ExamDeskService;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ExamDeskPolling {
    private final ExamDeskService desk;
    private final CareLinkClientProperties clients;

    public ExamDeskPolling(ExamDeskService desk, CareLinkClientProperties clients) {
        this.desk = desk;
        this.clients = clients;
    }

    @Scheduled(initialDelayString = "${carelink.exam.triage-poll-ms:30000}",
               fixedDelayString = "${carelink.exam.triage-poll-ms:30000}")
    public void poll() {
        if (!clients.getShen().configured()) return;
        try {
            var result = desk.scan();
            if (result.errors() > 0)
                LoggerFactory.getLogger(getClass()).warn("检查签到同步有 {} 单未确认",result.errors());
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("检查签到同步暂不可用 {}",ex.getClass().getSimpleName());
        }
    }
}

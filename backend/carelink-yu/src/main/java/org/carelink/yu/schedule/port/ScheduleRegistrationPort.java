package org.carelink.yu.schedule.port;

import org.carelink.yu.auth.LoginUser;

import java.util.Optional;

/**
 * 排班模块调用预约模块（杰）的组内端口：对应 REG-03（停诊/下架联动订单与候补）和 REG-04（恢复放号顺延候补）。
 * 杰交付真实实现后直接注册为 Spring Bean 即可自动替换默认桩实现。
 */
public interface ScheduleRegistrationPort {

    /** REG-03 停诊/下架返回摘要。 */
    record SuspensionResult(Long suspensionId, Long scheduleId, int affectedOrderCount) {
    }

    /**
     * REG-03：处理停诊或整周下架关联的挂号单、候补与停诊记录，参与排班侧的同一本地事务。
     */
    SuspensionResult cancelForSuspension(Long scheduleId, String reason, LoginUser actor);

    /**
     * REG-04：时段恢复开放后，尝试向候补队首发出预留通知，返回被通知的 waitlistId（无候补则返回 empty）。
     */
    Optional<Long> offerNext(Long slotId);
}

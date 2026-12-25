package org.carelink.yu.schedule.port;

import org.carelink.yu.auth.LoginUser;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * REG-03 / REG-04 本地默认桩：在预约模块尚未注册真实实现时保证排班模块可独立运行与测试。
 */
@Component
public class StubScheduleRegistrationPort implements ScheduleRegistrationPort {

    @Override
    public SuspensionResult cancelForSuspension(Long scheduleId, String reason, LoginUser actor) {
        return new SuspensionResult(null, scheduleId, 0);
    }

    @Override
    public Optional<Long> offerNext(Long slotId) {
        return Optional.empty();
    }
}

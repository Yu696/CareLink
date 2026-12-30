package org.carelink.yu.registration.support;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.registration.service.RegistrationSuspensionService;
import org.carelink.yu.registration.service.RegistrationWaitlistService;
import org.carelink.yu.schedule.port.ScheduleRegistrationPort;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** 为排班 S039 停诊 / S023 整周下架接入真实 REG-03 与 REG-04。 */
@Component
@Primary
@RequiredArgsConstructor
public class ScheduleRegistrationAdapter implements ScheduleRegistrationPort {
    private final RegistrationSuspensionService suspensionService;
    private final RegistrationWaitlistService waitlistService;

    @Override
    public SuspensionResult cancelForSuspension(Long scheduleId, String reason, LoginUser actor) {
        var result = suspensionService.cancelForSuspension(scheduleId, reason,
                actor == null ? null : actor.userId());
        return new SuspensionResult(result.suspensionId(), result.scheduleId(), result.affectedOrderCount());
    }

    @Override
    public Optional<Long> offerNext(Long slotId) {
        return Optional.ofNullable(waitlistService.offerNext(slotId));
    }
}

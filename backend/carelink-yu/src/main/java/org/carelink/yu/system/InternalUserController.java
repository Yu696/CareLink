package org.carelink.yu.system;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.api.UserSummary;
import org.carelink.common.*;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class InternalUserController {
    private final UserMapper users;

    @SecurityRequirement(name="internal")
    @GetMapping("/internal/v1/users/{userId}")
    public Result<UserSummary> summary(@PathVariable long userId) {
        var user = users.selectById(userId);
        if (user == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return Result.ok(new UserSummary(user.getId().toString(), user.getRealName(), user.getStatus()),
                MDC.get("traceId"));
    }
}

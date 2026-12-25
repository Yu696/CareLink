package org.carelink.example;

import org.carelink.common.Result;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅由 AuthFlowTest 导入。真实接口还应校验医生档案、科室和具体业务记录。 */
@RestController
public class TeamAccessExample {
    public record DoctorAccount(String userId, String username) {}

    @GetMapping("/api/v1/example/doctor")
    public Result<DoctorAccount> currentDoctor() {
        SecurityUtils.requireRole("DOCTOR");
        LoginUser actor = SecurityUtils.currentUser();
        var data = new DoctorAccount(actor.userId().toString(), actor.username());
        return Result.ok(data, MDC.get("traceId"));
    }
}

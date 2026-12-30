package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.medicalstaff.NurseService.NurseBrief;
import org.carelink.yu.medicalstaff.NurseService.NurseFilter;
import org.carelink.yu.medicalstaff.NurseService.NurseUserMapping;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** COM-14、COM-15、COM-16 跨组护士查询，仅受信服务通过 X-Service-Token 调用。 */
@RestController
@RequiredArgsConstructor
public class InternalNurseController {
    private final NurseService nurses;

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/nurses/by-user/{userId}")
    public Result<NurseUserMapping> byUser(@PathVariable long userId) {
        return Result.ok(nurses.getByUserId(userId), MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/nurses/{nurseId}")
    public Result<NurseBrief> detail(@PathVariable long nurseId) {
        return Result.ok(nurses.getBrief(nurseId), MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/nurses")
    public Result<PageResult<NurseBrief>> list(@RequestParam(required = false) Long departmentId,
                                               @RequestParam(required = false) String nurseType,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        return Result.ok(nurses.searchBrief(new NurseFilter(departmentId, nurseType, status, null, page, size)),
                MDC.get("traceId"));
    }
}

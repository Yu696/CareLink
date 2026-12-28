package org.carelink.yu.patient.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.patient.dto.*;
import org.carelink.yu.patient.enums.AccessPurpose;
import org.carelink.yu.patient.service.PatientService;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/**
 * COM-02、COM-03、COM-04、COM-18。仅受信服务携带 X-Service-Token 调用，
 * 调用方须通过 X-Actor-User-Id 传经验证的操作人账号。
 */
@RestController
@RequestMapping("/internal/v1/patients")
@RequiredArgsConstructor
@SecurityRequirement(name = "internal")
public class InternalPatientController {
    private final PatientService patients;

    public record AccessRequest(Long patientId, String purpose, Long registrationId,
                                Long encounterId, Long applicationId, String intakeRef) {}

    public record BatchResult(List<PatientBasic> items) {}

    @GetMapping("/{patientId}/basic")
    public Result<PatientBasic> basic(@PathVariable Long patientId,
                                      @RequestParam String purpose,
                                      @RequestParam(required = false) Long registrationId,
                                      @RequestParam(required = false) Long encounterId,
                                      @RequestParam(required = false) Long applicationId,
                                      @RequestParam(required = false) String intakeRef,
                                      @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor) {
        AccessPurpose parsed = parsePurpose(purpose);
        return Result.ok(patients.getBasic(requireActor(actor), patientId, parsed,
                registrationId, encounterId, applicationId, intakeRef), MDC.get("traceId"));
    }

    @PostMapping("/verify-access")
    public Result<AccessCheck> verifyAccess(@Valid @RequestBody AccessRequest input,
                                            @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor) {
        AccessPurpose parsed = parsePurpose(input.purpose());
        return Result.ok(patients.verifyAccess(requireActor(actor), input.patientId(), parsed,
                input.registrationId(), input.encounterId(), input.applicationId(), input.intakeRef()), MDC.get("traceId"));
    }

    @PostMapping("/batch")
    public Result<BatchResult> batch(@Valid @RequestBody BatchAccessRequest input,
                                     @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor) {
        List<PatientBasic> items = patients.batchBasic(requireActor(actor), input.purpose(), input.items());
        return Result.ok(new BatchResult(items), MDC.get("traceId"));
    }

    @GetMapping("/{patientId}/self")
    public Result<SelfCheck> self(@PathVariable Long patientId,
                                  @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor) {
        return Result.ok(patients.verifySelf(patientId, requireActor(actor)), MDC.get("traceId"));
    }

    private static Long requireActor(Long actor) {
        if (actor == null) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN, "缺少受信操作人上下文");
        return actor;
    }

    private static AccessPurpose parsePurpose(String value) {
        AccessPurpose purpose = AccessPurpose.parse(value);
        if (purpose == null) throw new BusinessException(ErrorCode.COMMON_INVALID, "purpose 不合法");
        return purpose;
    }
}

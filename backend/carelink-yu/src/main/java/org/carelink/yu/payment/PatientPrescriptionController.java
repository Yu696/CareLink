package org.carelink.yu.payment;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/registration/orders/{registrationId}/prescriptions")
@RequiredArgsConstructor
public class PatientPrescriptionController {
    private final RegistrationOrderMapper registrations;
    private final PatientAccessPort patients;
    private final PatientCheckInService shen;
    private final PaymentOrderMapper bills;

    public record View(String prescriptionNo, String pharmacyStatus, BigDecimal totalAmount,
                       String payOrderNo, String payStatus) {}

    private RegistrationOrder own(Long id) {
        SecurityUtils.requireRole("PATIENT");
        var row = registrations.selectById(id);
        if (row == null || !patients.isSelf(SecurityUtils.userId(), row.getPatientId()))
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅已核验的就诊人本人可查看处方和签到");
        if (!List.of("CHECKED_IN", "VISITED").contains(row.getStatus()))
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT, "请先完成本次门诊签到");
        return row;
    }

    @GetMapping
    public Result<List<View>> list(@PathVariable Long registrationId, @RequestHeader("Authorization") String bearer) {
        var visit = own(registrationId);
        var rows = shen.prescriptions(registrationId, visit.getPatientId(), bearer);
        Map<String, PaymentOrder> byNo = rows.isEmpty() ? Map.of() :
                bills.selectList(Wrappers.<PaymentOrder>lambdaQuery()
                        .eq(PaymentOrder::getUserId, SecurityUtils.userId())
                        .eq(PaymentOrder::getPatientId, visit.getPatientId())
                        .eq(PaymentOrder::getBizType, PaymentService.PRESCRIPTION)
                        .in(PaymentOrder::getBizOrderNo, rows.stream().map(PatientCheckInService.Rx::prescriptionNo).toList()))
                .stream().collect(Collectors.toMap(PaymentOrder::getBizOrderNo, b -> b));
        return Result.ok(rows.stream().map(row -> {
            var bill = byNo.get(row.prescriptionNo());
            return new View(row.prescriptionNo(), row.pharmacyStatus(), bill == null ? row.totalAmount() : bill.getAmount(),
                    bill == null ? null : bill.getPayOrderNo(), bill == null ? null : bill.getStatus());
        }).toList(), MDC.get("traceId"));
    }

    @PostMapping("/{prescriptionNo}/check-in")
    public Result<PatientCheckInService.Receipt> checkIn(@PathVariable Long registrationId,
            @PathVariable String prescriptionNo, @RequestHeader("Authorization") String bearer) {
        var visit = own(registrationId);
        return Result.ok(shen.checkInRx(registrationId, visit.getPatientId(), prescriptionNo, bearer), MDC.get("traceId"));
    }
}

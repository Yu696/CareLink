package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.OutpatientPrescriptionView;
import com.carelink.li.service.PharmacyPrescriptionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 药房工作站读取门诊医生处方明细；数据透传自沈组 SH-RX-06，不保存本地副本。
 * <p>接口挂在已对外放行的药房队列前缀下，避免新增顶层路径被现有 Nginx 路由规则拦截。</p>
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-queue")
public class PharmacyPrescriptionController {

    private final PharmacyPrescriptionService pharmacyPrescriptionService;

    public PharmacyPrescriptionController(PharmacyPrescriptionService pharmacyPrescriptionService) {
        this.pharmacyPrescriptionService = pharmacyPrescriptionService;
    }

    @GetMapping("/prescriptions/{prescriptionNo}")
    public Result<OutpatientPrescriptionView> get(@PathVariable String prescriptionNo) {
        return Result.ok(pharmacyPrescriptionService.get(prescriptionNo));
    }
}

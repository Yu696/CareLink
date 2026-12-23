package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.StaffDirectoryPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 跨组端口默认实现：联调地址、服务身份和鉴权方式尚未由组长/刘天明提供，因此不猜测 URL 或凭证，
 * 默认只返回「外部依赖尚未配置」（HTTP 503），不伪造成功。测试用 @MockBean 替换，后续真实 HTTP
 * 适配器在同一端口下接入。
 */
@Configuration
public class ExternalPortConfiguration {

    @Bean
    public PharmacyCheckInPort pharmacyCheckInPort() {
        return prescriptionNo -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-CHK-04 药房签到查询适配器尚未配置");
        };
    }

    @Bean
    public PrescriptionQueryPort prescriptionQueryPort() {
        return prescriptionNo -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组 SH-RX-06 处方查询适配器尚未配置");
        };
    }

    @Bean
    public StaffDirectoryPort staffDirectoryPort() {
        return (doctorId, roleCode, departmentId) -> {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 COM-07 人员目录查询适配器尚未配置");
        };
    }
}

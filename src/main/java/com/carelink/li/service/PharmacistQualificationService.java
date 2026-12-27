package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.entity.Pharmacist;
import com.carelink.li.mapper.PharmacistMapper;
import com.carelink.li.port.StaffDirectoryPort;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 药师实际操作资格校验（叫号、审方、发药共用）：
 * <ol>
 *   <li>入参 pharmacistId 必须是余组 doctor.id，而非李组 pharmacist.id；</li>
 *   <li>李组 pharmacist 扩展档案存在且 on_duty=1，并给出药房科室；</li>
 *   <li>余组 COM-07 按 roleCode=PHARMACIST + 李组药房 departmentId 复核岗位、科室和档案状态。</li>
 * </ol>
 * <p>任职/在岗不满足统一返回 403；余组目录不可用或返回异常时抛 UNAVAILABLE，不能当作资格通过。</p>
 */
@Service
public class PharmacistQualificationService {

    public static final String ROLE_PHARMACIST = "PHARMACIST";
    public static final String DOCTOR_STATUS_ACTIVE = "ACTIVE";
    private static final Pattern ID_PATTERN = Pattern.compile("[0-9]{1,19}");

    private final PharmacistMapper pharmacistMapper;
    private final StaffDirectoryPort staffDirectoryPort;

    public PharmacistQualificationService(PharmacistMapper pharmacistMapper, StaffDirectoryPort staffDirectoryPort) {
        this.pharmacistMapper = pharmacistMapper;
        this.staffDirectoryPort = staffDirectoryPort;
    }

    /**
     * 校验通过返回规范化后的余组 doctorId。
     */
    public long requireOnDutyPharmacist(String rawDoctorId) {
        long doctorId = parseDoctorId(rawDoctorId);
        String doctorText = String.valueOf(doctorId);

        Pharmacist local = pharmacistMapper.selectOne(Wrappers.<Pharmacist>lambdaQuery()
                .eq(Pharmacist::getDoctorId, doctorId));
        if (local == null) {
            throw denied("该人员不是已登记的药房药师: " + doctorText);
        }
        if (!Boolean.TRUE.equals(local.getOnDuty())) {
            throw denied("药师当前未在岗: " + doctorText);
        }
        if (local.getDepartmentId() == null) {
            throw denied("药师扩展档案缺少所属科室: " + doctorText);
        }
        String departmentText = String.valueOf(local.getDepartmentId());

        Optional<DoctorBriefView> found = staffDirectoryPort.findDoctor(doctorText, ROLE_PHARMACIST, departmentText);
        if (found == null || found.isEmpty()) {
            throw denied("余组未确认该医生具备 PHARMACIST 岗位及科室资格: " + doctorText);
        }
        DoctorBriefView doctor = found.get();
        if (doctor.doctorId() != null && !doctorText.equals(doctor.doctorId())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组返回的医生档案与请求不一致");
        }
        if (!DOCTOR_STATUS_ACTIVE.equals(doctor.status())) {
            throw denied("医生档案不是有效在职状态: " + doctorText);
        }
        boolean departmentMatches = doctor.departments() != null && doctor.departments().stream()
                .anyMatch(department -> department != null && departmentText.equals(department.departmentId()));
        if (!departmentMatches) {
            throw denied("药师执业科室与李组药房科室不匹配: " + doctorText);
        }
        return doctorId;
    }

    public static long parseDoctorId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID, "doctorId 不能为空");
        }
        String value = raw.strip();
        if (!ID_PATTERN.matcher(value).matches()) {
            throw new BizException(ErrorCode.INVALID, "doctorId 格式不正确");
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw new BizException(ErrorCode.INVALID, "doctorId 必须为正整数");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID, "doctorId 格式不正确");
        }
    }

    private static BizException denied(String message) {
        return new BizException(ErrorCode.FORBIDDEN, message);
    }
}

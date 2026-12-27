package com.carelink.li.port;

import com.carelink.li.dto.ref.DoctorBriefView;

import java.util.Optional;

/**
 * 余组人员目录适配端口，对应 COM-07 GET /internal/v1/doctors/{doctorId}?departmentId=&amp;roleCode=。
 * <p>返回 empty 表示余组明确返回 404（无匹配的岗位/科室资格）；无权限或外部失败应抛出
 * BizException(ErrorCode.UNAVAILABLE / FORBIDDEN)，不能当作资格通过。</p>
 */
public interface StaffDirectoryPort {

    Optional<DoctorBriefView> findDoctor(String doctorId, String roleCode, String departmentId);
}

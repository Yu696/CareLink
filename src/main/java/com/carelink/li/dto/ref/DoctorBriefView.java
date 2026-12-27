package com.carelink.li.dto.ref;

import java.util.List;

/**
 * 余组 COM-07 / COM-08 返回的医生只读投影（DoctorBrief）。本组不保存医生主数据。
 */
public record DoctorBriefView(String doctorId,
                              String doctorName,
                              String title,
                              String specialty,
                              List<String> specialtyTags,
                              String status,
                              List<Department> departments) {

    public record Department(String departmentId, String departmentName, Boolean isPrimary, Boolean outpatientEnabled) {
    }
}

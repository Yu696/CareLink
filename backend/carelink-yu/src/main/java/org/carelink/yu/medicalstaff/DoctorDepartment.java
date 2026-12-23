package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PUB-E08 医生科室关联（执业关系与门诊接诊开关）。 */
@Getter
@Setter
@TableName("doctor_department")
public class DoctorDepartment extends BaseEntity {
    private Long doctorId;
    private Long departmentId;
    private Boolean isPrimary;
    private Boolean outpatientEnabled;
    private String status;
}

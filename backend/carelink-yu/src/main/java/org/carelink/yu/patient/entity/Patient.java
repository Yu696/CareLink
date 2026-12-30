package org.carelink.yu.patient.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("patient")
public class Patient extends BaseEntity {
    private String patientNo;
    private String patientName;
    private String gender;
    private LocalDate birthDate;
    private String idCard;
    private String phone;
    private String address;
    private String emergencyContact;
    private String emergencyPhone;
    private String status;
    private Boolean deleted;
    private String insuranceType;
}

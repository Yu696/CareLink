package org.carelink.yu.patient.dto;

import java.time.LocalDate;

/** 跨组患者基础资料投影，字段按用途裁剪，未知字段保持 null。 */
public record PatientBasic(Long patientId, String patientNo, String patientName, String gender,
                           LocalDate birthDate, Integer age, String ageUnit, String insuranceType) {}

package org.carelink.yu.patient.dto;

import java.time.LocalDate;

public record PatientView(Long patientId, String patientNo, String patientName, String gender,
                          LocalDate birthDate, String phone, String insuranceType,
                          String address, String emergencyContact, String emergencyPhone) {}

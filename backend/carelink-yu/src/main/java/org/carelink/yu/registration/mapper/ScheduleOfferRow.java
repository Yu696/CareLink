package org.carelink.yu.registration.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

@Data
public class ScheduleOfferRow {
    private Long scheduleId;
    private Long weekPlanId;
    private String scheduleStatus;
    private String planStatus;
    private Long doctorId;
    private String doctorName;
    private String doctorTitle;
    private Long departmentId;
    private String departmentName;
    private Long roomId;
    private String roomName;
    private Long shiftPeriodId;
    private String shiftPeriodName;
    private LocalDate workDate;
    private LocalDateTime startTime;
    private Long registrationLevelId;
    private String registrationLevelName;
    private BigDecimal registrationFee;
    private Boolean outpatientQualified;
}

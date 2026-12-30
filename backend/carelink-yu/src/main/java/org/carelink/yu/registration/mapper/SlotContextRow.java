package org.carelink.yu.registration.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

/** SCH-01 时段上下文投影。 */
@Data
public class SlotContextRow {
    private Long scheduleId;
    private Long slotId;
    private Long weekPlanId;
    private String planStatus;
    private String scheduleStatus;
    private String slotStatus;
    private Long doctorId;
    private Long doctorUserId;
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
    private LocalDateTime endTime;
    private Integer capacity;
    private Integer bookedCount;
    private Integer heldCount;
    private Integer slotVersion;
    private Integer scheduleVersion;
    private Long registrationLevelId;
    private String registrationLevelName;
    private BigDecimal registrationFee;
    private Integer slotDurationMinutes;
    private Boolean outpatientQualified;

    public int remainingCount() {
        return capacity - bookedCount - heldCount;
    }
}

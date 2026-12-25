package org.carelink.yu.registration.mapper;

import java.time.LocalDateTime;
import lombok.Data;

@Data
public class ScheduleSlotRow {
    private Long slotId;
    private Long scheduleId;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private Integer capacity;
    private Integer bookedCount;
    private Integer heldCount;
    private String status;
    private Integer version;
}

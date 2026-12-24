package org.carelink.yu.registration.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("registration_order")
public class RegistrationOrder extends BaseEntity {
    private String orderNo;
    private String idempotencyKey;
    private Long userId;
    private Long patientId;
    private String patientName;
    private String patientPhone;
    private Long doctorId;
    private String doctorName;
    private String doctorTitle;
    private Long departmentId;
    private String departmentName;
    private Long scheduleId;
    private Long slotId;
    private Long roomId;
    private String roomName;
    private Long shiftPeriodId;
    private Long registrationLevelId;
    private String registrationLevelName;
    private BigDecimal registrationFee;
    private LocalDate visitDate;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private Integer queueNo;
    private String payOrderNo;
    private String payStatus;
    private String refundNo;
    private String status;
    private String sourceType;
    private Long sourceId;
    private String selectionMode;
    private Long previousOrderId;
    private String cancelReason;
    private LocalDateTime paidAt;
    private LocalDateTime refundedAt;
    private LocalDateTime checkedInAt;
    private LocalDateTime visitFinishedAt;
    private LocalDateTime cancelledAt;
    private Integer version;
}

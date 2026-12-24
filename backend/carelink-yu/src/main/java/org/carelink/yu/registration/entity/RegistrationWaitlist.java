package org.carelink.yu.registration.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("registration_waitlist")
public class RegistrationWaitlist extends BaseEntity {
    private String waitNo;
    private Long userId;
    private Long patientId;
    private String patientName;
    private String patientPhone;
    private Long scheduleId;
    private Long targetSlotId;
    private Long assignedSlotId;
    private String type;
    private String status;
    private String remark;
    private LocalDateTime notifiedAt;
    private LocalDateTime expiresAt;
    private Long convertedRegistrationId;
    private Long auditBy;
    private LocalDateTime auditTime;
    private String rejectReason;
    private Integer version;
}

package org.carelink.yu.registration.dto;

import java.time.Instant;

public record WaitView(Long waitlistId, String waitNo, Long patientId, Long scheduleId,
                       Long targetSlotId, Long assignedSlotId, String type, String status,
                       Instant notifiedAt, Instant expiresAt,
                       Long convertedRegistrationId, String rejectReason) {}

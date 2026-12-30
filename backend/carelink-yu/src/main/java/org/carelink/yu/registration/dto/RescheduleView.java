package org.carelink.yu.registration.dto;

public record RescheduleView(Long oldRegistrationId, String oldStatus,
                             String refundNo, CreatedOrder newRegistration) {}

package org.carelink.yu.patient.dto;

import java.time.Instant;

public record RelationResult(Long relationId, String status, Instant verifiedAt) {}

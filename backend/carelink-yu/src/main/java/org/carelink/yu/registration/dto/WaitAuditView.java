package org.carelink.yu.registration.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record WaitAuditView(@JsonProperty("wait") WaitView waitView, CreatedOrder registration) {}

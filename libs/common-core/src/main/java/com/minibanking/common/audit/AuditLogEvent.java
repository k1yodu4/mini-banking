package com.minibanking.common.audit;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditLogEvent {
    private String actor;
    private String role;
    private Instant timestamp;
    private String ipAddress;
    private String action;
    private String targetEntity;
    private String targetId;
    private String oldValue;
    private String newValue;
    private String status;
    private String description;
}

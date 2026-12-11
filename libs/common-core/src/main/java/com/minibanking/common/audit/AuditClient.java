package com.minibanking.common.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

public class AuditClient {
    private static final Logger log = LoggerFactory.getLogger(AuditClient.class);

    private final String auditServiceUrl;
    private final String internalSecret;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public AuditClient(String auditServiceUrl, String internalSecret) {
        this.auditServiceUrl = auditServiceUrl.endsWith("/")
                ? auditServiceUrl.substring(0, auditServiceUrl.length() - 1)
                : auditServiceUrl;
        this.internalSecret = internalSecret;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        this.objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    public void logAction(String action,
                          String targetEntity,
                          String targetId,
                          Object oldObj,
                          Object newObj,
                          String description) {
        UserPrincipal principal = SecurityContext.get();
        String actor = principal != null ? principal.getUsername() : "SYSTEM";
        String role = principal != null && principal.getRole() != null ? principal.getRole().name() : "SYSTEM";
        String ip = SecurityContext.getClientIp();
        logExplicit(actor, role, ip, action, targetEntity, targetId, oldObj, newObj, "SUCCESS", description);
    }

    public void logExplicit(String actor,
                            String role,
                            String ipAddress,
                            String action,
                            String targetEntity,
                            String targetId,
                            Object oldObj,
                            Object newObj,
                            String status,
                            String description) {
        try {
            AuditLogEvent event = AuditLogEvent.builder()
                    .actor(actor != null ? actor : "ANONYMOUS")
                    .role(role != null ? role : "ANONYMOUS")
                    .timestamp(Instant.now())
                    .ipAddress(ipAddress != null ? ipAddress : "unknown")
                    .action(action)
                    .targetEntity(targetEntity)
                    .targetId(targetId)
                    .oldValue(toJsonString(oldObj))
                    .newValue(toJsonString(newObj))
                    .status(status != null ? status : "SUCCESS")
                    .description(description)
                    .build();

            String payload = objectMapper.writeValueAsString(event);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(auditServiceUrl + "/api/v1/internal/audit-logs"))
                    .timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json")
                    .header("X-Internal-Secret", internalSecret)
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            httpClient.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                    .exceptionally(ex -> {
                        log.warn("Async audit delivery failed for action={}: {}", action, ex.getMessage());
                        return null;
                    });
        } catch (Exception e) {
            log.warn("Failed to serialize audit log for action={}: {}", action, e.getMessage());
        }
    }

    private String toJsonString(Object obj) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof String s) {
            return s;
        }
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return String.valueOf(obj);
        }
    }
}

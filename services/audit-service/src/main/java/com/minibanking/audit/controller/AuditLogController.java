package com.minibanking.audit.controller;

import com.minibanking.audit.entity.AuditLog;
import com.minibanking.audit.repository.AuditLogRepository;
import com.minibanking.common.audit.AuditLogEvent;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@RestController
public class AuditLogController {
    private static final Logger log = LoggerFactory.getLogger(AuditLogController.class);

    private final AuditLogRepository auditLogRepository;
    private final String internalSecret;

    public AuditLogController(AuditLogRepository auditLogRepository,
                              @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret) {
        this.auditLogRepository = auditLogRepository;
        this.internalSecret = internalSecret;
    }

    @PostMapping("/api/v1/internal/audit-logs")
    public ApiResponse<AuditLog> recordInternal(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestBody AuditLogEvent event) {
        if (!internalSecret.equals(secret)) {
            throw BusinessException.forbidden("Invalid internal secret");
        }
        AuditLog entity = AuditLog.builder()
                .actor(event.getActor() != null ? event.getActor() : "SYSTEM")
                .role(event.getRole() != null ? event.getRole() : "SYSTEM")
                .timestamp(event.getTimestamp() != null ? event.getTimestamp() : Instant.now())
                .ipAddress(event.getIpAddress())
                .action(event.getAction() != null ? event.getAction() : "UNKNOWN")
                .targetEntity(event.getTargetEntity() != null ? event.getTargetEntity() : "UNKNOWN")
                .targetId(event.getTargetId())
                .oldValue(event.getOldValue())
                .newValue(event.getNewValue())
                .status(event.getStatus() != null ? event.getStatus() : "SUCCESS")
                .description(event.getDescription())
                .build();
        return ApiResponse.ok(auditLogRepository.save(entity));
    }

    @GetMapping("/api/v1/audit-logs")
    public ApiResponse<PageResponse<AuditLog>> searchAuditLogs(
            @RequestParam(name = "actor", required = false) String actor,
            @RequestParam(name = "role", required = false) String role,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "targetEntity", required = false) String targetEntity,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "fromDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(name = "toDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        SecurityContext.requireAdmin();

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));

        try {
            Specification<AuditLog> spec = (root, query, cb) -> {
                List<Predicate> predicates = new ArrayList<>();
                if (actor != null && !actor.isBlank()) {
                    predicates.add(cb.like(cb.lower(root.get("actor")), "%" + actor.trim().toLowerCase() + "%"));
                }
                if (role != null && !role.isBlank()) {
                    predicates.add(cb.equal(root.get("role"), role.trim().toUpperCase()));
                }
                if (action != null && !action.isBlank()) {
                    predicates.add(cb.equal(root.get("action"), action.trim().toUpperCase()));
                }
                if (targetEntity != null && !targetEntity.isBlank()) {
                    predicates.add(cb.equal(root.get("targetEntity"), targetEntity.trim().toUpperCase()));
                }
                if (keyword != null && !keyword.isBlank()) {
                    String pat = "%" + keyword.trim().toLowerCase() + "%";
                    predicates.add(cb.or(
                            cb.like(cb.lower(root.get("actor")), pat),
                            cb.like(cb.lower(root.get("action")), pat),
                            cb.like(cb.lower(cb.coalesce(root.get("targetId"), "")), pat),
                            cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pat)
                    ));
                }
                if (fromDate != null) {
                    predicates.add(cb.greaterThanOrEqualTo(root.get("timestamp"),
                            fromDate.atStartOfDay().toInstant(ZoneOffset.UTC)));
                }
                if (toDate != null) {
                    predicates.add(cb.lessThan(root.get("timestamp"),
                            toDate.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
                }
                return cb.and(predicates.toArray(new Predicate[0]));
            };

            Page<AuditLog> result = auditLogRepository.findAll(
                    spec,
                    PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "timestamp"))
            );

            return ApiResponse.ok(PageResponse.<AuditLog>builder()
                    .content(result.getContent())
                    .page(result.getNumber())
                    .size(result.getSize())
                    .totalElements(result.getTotalElements())
                    .totalPages(result.getTotalPages())
                    .build());
        } catch (Exception ex) {
            log.error("Failed GET /api/v1/audit-logs with params [actor={}, role={}, action={}, targetEntity={}, keyword={}, fromDate={}, toDate={}, page={}, size={}]",
                    actor, role, action, targetEntity, keyword, fromDate, toDate, page, size, ex);
            throw ex;
        }
    }
}

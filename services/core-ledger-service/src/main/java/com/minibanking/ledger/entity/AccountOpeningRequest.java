package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "account_opening_requests", schema = "ledger", indexes = {
        @Index(name = "idx_aor_customer_status", columnList = "customer_id,status"),
        @Index(name = "idx_aor_user_id", columnList = "user_id"),
        @Index(name = "idx_aor_status", columnList = "status")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AccountOpeningRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "requested_account_type", nullable = false, length = 20)
    private AccountType requestedAccountType; // PAYMENT

    @Column(nullable = false, length = 20)
    private String status; // PENDING, APPROVED, REJECTED

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "reviewed_by_user_id")
    private UUID reviewedByUserId;

    @Column(name = "reviewed_by_username", length = 80)
    private String reviewedByUsername;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "rejection_reason", length = 400)
    private String rejectionReason;

    @Column(name = "created_account_id")
    private Long createdAccountId;

    @Column(name = "created_account_number", length = 30)
    private String createdAccountNumber;

    @PrePersist
    public void prePersist() {
        if (requestedAt == null) {
            requestedAt = Instant.now();
        }
        if (status == null) {
            status = "PENDING";
        }
        if (requestedAccountType == null) {
            requestedAccountType = AccountType.PAYMENT;
        }
    }
}

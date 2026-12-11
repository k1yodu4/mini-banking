package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "adjustment_requests", schema = "ledger", indexes = {
        @Index(name = "idx_adj_status", columnList = "status"),
        @Index(name = "idx_adj_ref_tx", columnList = "reference_transaction_id")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdjustmentRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference_transaction_id")
    private UUID referenceTransactionId;

    @Column(name = "reference_transaction_code", length = 50)
    private String referenceTransactionCode;

    @Column(name = "debit_account_id", nullable = false)
    private Long debitAccountId;

    @Column(name = "debit_account_number", nullable = false, length = 30)
    private String debitAccountNumber;

    @Column(name = "credit_account_id", nullable = false)
    private Long creditAccountId;

    @Column(name = "credit_account_number", nullable = false, length = 30)
    private String creditAccountNumber;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 400)
    private String reason;

    @Column(nullable = false, length = 20)
    private String status; // PENDING, APPROVED, REJECTED

    @Column(name = "created_by_user_id", nullable = false)
    private UUID createdByUserId;

    @Column(name = "created_by_username", nullable = false, length = 80)
    private String createdByUsername;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "reviewed_by_user_id")
    private UUID reviewedByUserId;

    @Column(name = "reviewed_by_username", length = 80)
    private String reviewedByUsername;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_note", length = 400)
    private String reviewNote;

    @Column(name = "adjustment_transaction_id")
    private UUID adjustmentTransactionId;

    @Column(name = "adjustment_transaction_code", length = 50)
    private String adjustmentTransactionCode;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = "PENDING";
        }
        if (amount != null) {
            amount = amount.setScale(4, RoundingMode.HALF_UP);
        }
    }
}

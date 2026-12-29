package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "mobile_top_up_orders",
    schema = "ledger",
    indexes = {
        @Index(name = "idx_mobile_topup_code", columnList = "order_code", unique = true),
        @Index(name = "idx_mobile_topup_idem", columnList = "idempotency_key", unique = true),
        @Index(name = "idx_mobile_topup_user", columnList = "user_id, created_at"),
        @Index(name = "idx_mobile_topup_status", columnList = "status, created_at")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MobileTopUpOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_code", nullable = false, unique = true, length = 40)
    private String orderCode;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120)
    private String idempotencyKey;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "source_account_id", nullable = false)
    private Long sourceAccountId;

    @Column(name = "source_account_number", nullable = false, length = 32)
    private String sourceAccountNumber;

    @Column(name = "source_account_name", nullable = false, length = 160)
    private String sourceAccountName;

    @Column(name = "phone_number", nullable = false, length = 16)
    private String phoneNumber;

    @Column(nullable = false, length = 40)
    private String carrier;

    @Column(name = "face_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal faceValue;

    @Column(name = "discount_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal discountRate;

    @Column(name = "payable_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal payableAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MobileTopUpStatus status;

    @Column(name = "debit_transaction_id", nullable = false)
    private UUID debitTransactionId;

    @Column(name = "refund_transaction_id")
    private UUID refundTransactionId;

    @Column(name = "refunded", nullable = false)
    private boolean refunded;

    @Column(name = "claimed_by", length = 100)
    private String claimedBy;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "completed_by", length = 100)
    private String completedBy;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "carrier_ref_code", length = 120)
    private String carrierRefCode;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        this.updatedAt = Instant.now();
    }
}

package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "top_up_orders",
    schema = "ledger",
    indexes = {
        @Index(name = "idx_topup_order_code", columnList = "order_code", unique = true),
        @Index(name = "idx_topup_user_created", columnList = "user_id, created_at"),
        @Index(name = "idx_topup_status_expires", columnList = "status, expires_at")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopUpOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_code", nullable = false, unique = true, length = 40)
    private String orderCode;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "customer_email", length = 180)
    private String customerEmail;

    @Column(name = "destination_account_id", nullable = false)
    private Long destinationAccountId;

    @Column(name = "destination_account_number", nullable = false, length = 32)
    private String destinationAccountNumber;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "received_amount", precision = 19, scale = 4)
    private BigDecimal receivedAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private TopUpStatus status;

    @Column(name = "transfer_content", nullable = false, length = 120)
    private String transferContent;

    @Column(name = "qr_image_url", length = 500)
    private String qrImageUrl;

    @Column(name = "bank_name", length = 100)
    private String bankName;

    @Column(name = "merchant_account", length = 40)
    private String merchantAccount;

    @Column(name = "merchant_name", length = 120)
    private String merchantName;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "webhook_event_id", unique = true, length = 120)
    private String webhookEventId;

    @Column(name = "transaction_id")
    private UUID transactionId;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "reviewed_by", length = 100)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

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

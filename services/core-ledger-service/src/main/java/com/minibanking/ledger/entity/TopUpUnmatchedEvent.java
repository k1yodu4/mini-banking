package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "top_up_unmatched_events",
    schema = "ledger",
    indexes = {
        @Index(name = "idx_topup_unmatched_event_id", columnList = "webhook_event_id", unique = true),
        @Index(name = "idx_topup_unmatched_status", columnList = "status, received_at")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopUpUnmatchedEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "webhook_event_id", nullable = false, unique = true, length = 120)
    private String webhookEventId;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "transfer_content", length = 255)
    private String transferContent;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 24)
    private String status; // PENDING_REVIEW, CREDITED, REFUNDED

    @Column(name = "target_account_number", length = 32)
    private String targetAccountNumber;

    @Column(name = "transaction_id")
    private UUID transactionId;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @Column(name = "reviewed_by", length = 100)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @PrePersist
    void prePersist() {
        if (this.receivedAt == null) {
            this.receivedAt = Instant.now();
        }
    }
}

package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "card_purchase_orders",
    schema = "ledger",
    indexes = {
        @Index(name = "idx_card_buy_req_id", columnList = "request_id", unique = true),
        @Index(name = "idx_card_buy_idem", columnList = "idempotency_key", unique = true),
        @Index(name = "idx_card_buy_user", columnList = "user_id, created_at")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CardPurchaseOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "request_id", nullable = false, unique = true, length = 60)
    private String requestId;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120)
    private String idempotencyKey;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "source_account_id", nullable = false)
    private Long sourceAccountId;

    @Column(name = "source_account_number", nullable = false, length = 32)
    private String sourceAccountNumber;

    @Column(name = "service_code", nullable = false, length = 40)
    private String serviceCode;

    @Column(name = "card_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal cardValue;

    @Column(nullable = false)
    private int qty;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount;

    @Column(nullable = false, length = 24)
    private String status; // PROCESSING, SUCCESS, FAILED

    @Column(name = "nappay_order_code", length = 80)
    private String nappayOrderCode;

    @Column(name = "cards_json", columnDefinition = "TEXT")
    private String cardsJson;

    @Column(name = "debit_transaction_id", nullable = false)
    private UUID debitTransactionId;

    @Column(name = "refund_transaction_id")
    private UUID refundTransactionId;

    @Column(nullable = false)
    private boolean refunded;

    @Column(name = "message", length = 500)
    private String message;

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

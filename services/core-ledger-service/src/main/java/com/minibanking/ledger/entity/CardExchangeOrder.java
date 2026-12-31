package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "card_exchange_orders",
    schema = "ledger",
    indexes = {
        @Index(name = "idx_card_ex_req_id", columnList = "request_id", unique = true),
        @Index(name = "idx_card_ex_user", columnList = "user_id, created_at")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CardExchangeOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "request_id", nullable = false, unique = true, length = 60)
    private String requestId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "destination_account_id", nullable = false)
    private Long destinationAccountId;

    @Column(name = "destination_account_number", nullable = false, length = 32)
    private String destinationAccountNumber;

    @Column(nullable = false, length = 32)
    private String telco;

    @Column(nullable = false, length = 64)
    private String serial;

    @Column(nullable = false, length = 64)
    private String code;

    @Column(name = "declared_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal declaredValue;

    @Column(name = "real_value", precision = 19, scale = 4)
    private BigDecimal realValue;

    @Column(name = "received_amount", precision = 19, scale = 4)
    private BigDecimal receivedAmount;

    @Column(name = "nappay_status", nullable = false)
    private int nappayStatus; // 99=PENDING, 1=VALID_CARD, 2=WRONG_VALUE, 3=INVALID_CARD, 4=MAINTENANCE

    @Column(name = "status_label", nullable = false, length = 32)
    private String statusLabel; // PENDING, SUCCESS, WRONG_VALUE, FAILED

    @Column(name = "nappay_trans_id")
    private Long nappayTransId;

    @Column(name = "credit_transaction_id")
    private UUID creditTransactionId;

    @Column(nullable = false)
    private boolean credited;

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

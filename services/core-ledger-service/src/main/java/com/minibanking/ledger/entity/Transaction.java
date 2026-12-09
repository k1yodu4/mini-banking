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
@Table(name = "transactions", schema = "ledger", indexes = {
        @Index(name = "idx_tx_ref_code", columnList = "reference_code", unique = true),
        @Index(name = "idx_tx_src_acc", columnList = "source_account_id"),
        @Index(name = "idx_tx_dst_acc", columnList = "destination_account_id"),
        @Index(name = "idx_tx_created_at", columnList = "created_at")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Transaction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reference_code", nullable = false, unique = true, length = 50)
    private String referenceCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TransactionType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status;

    @Column(name = "source_account_id")
    private Long sourceAccountId;

    @Column(name = "source_account_number", length = 30)
    private String sourceAccountNumber;

    @Column(name = "destination_account_id")
    private Long destinationAccountId;

    @Column(name = "destination_account_number", length = 30)
    private String destinationAccountNumber;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 10)
    private String currency;

    @Column(length = 300)
    private String description;

    @Column(name = "idempotency_key", length = 120)
    private String idempotencyKey;

    @Column(name = "original_transaction_id")
    private UUID originalTransactionId;

    @Column(name = "reversed_by_transaction_id")
    private UUID reversedByTransactionId;

    @Column(name = "created_by", length = 80)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (currency == null) {
            currency = "VND";
        }
        if (amount != null) {
            amount = amount.setScale(4, RoundingMode.HALF_UP);
        }
    }
}

package com.minibanking.ledger.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "ledger_entries", schema = "ledger", indexes = {
        @Index(name = "idx_le_tx_id", columnList = "transaction_id"),
        @Index(name = "idx_le_acc_created", columnList = "account_id,created_at")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LedgerEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "reference_code", nullable = false, updatable = false, length = 50)
    private String referenceCode;

    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    @Column(name = "account_number", nullable = false, updatable = false, length = 30)
    private String accountNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, updatable = false, length = 10)
    private EntryType entryType;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "balance_after", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal balanceAfter;

    @Column(updatable = false, length = 300)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (amount != null) {
            amount = amount.setScale(4, RoundingMode.HALF_UP);
        }
        if (balanceAfter != null) {
            balanceAfter = balanceAfter.setScale(4, RoundingMode.HALF_UP);
        }
    }
}

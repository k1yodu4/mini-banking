package com.minibanking.saving.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "saving_deposits", schema = "saving", indexes = {
        @Index(name = "idx_sd_user_id", columnList = "user_id"),
        @Index(name = "idx_sd_number", columnList = "deposit_number", unique = true)
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SavingDeposit {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "deposit_number", nullable = false, unique = true, length = 40)
    private String depositNumber;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "source_payment_account_id", nullable = false)
    private Long sourcePaymentAccountId;

    @Column(name = "source_payment_account_number", length = 30)
    private String sourcePaymentAccountNumber;

    @Column(name = "saving_account_id", nullable = false)
    private Long savingAccountId;

    @Column(name = "saving_account_number", nullable = false, length = 30)
    private String savingAccountNumber;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "product_name", nullable = false, length = 80)
    private String productName;

    @Column(name = "term_months", nullable = false)
    private Integer termMonths;

    @Column(name = "annual_interest_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal annualInterestRate;

    @Column(name = "early_settlement_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal earlySettlementRate;

    @Column(name = "principal_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal principalAmount;

    @Column(name = "expected_interest", nullable = false, precision = 19, scale = 4)
    private BigDecimal expectedInterest;

    @Column(name = "settled_interest", precision = 19, scale = 4)
    private BigDecimal settledInterest;

    @Column(name = "total_settled_amount", precision = 19, scale = 4)
    private BigDecimal totalSettledAmount;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "maturity_date", nullable = false)
    private LocalDate maturityDate;

    @Column(nullable = false, length = 20)
    private String status; // ACTIVE, SETTLED

    @Column(name = "open_transaction_ref", length = 50)
    private String openTransactionRef;

    @Column(name = "settle_transaction_ref", length = 50)
    private String settleTransactionRef;

    @Column(name = "open_idempotency_key", unique = true, length = 120)
    private String openIdempotencyKey;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = "ACTIVE";
        }
    }
}

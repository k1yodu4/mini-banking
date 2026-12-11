package com.minibanking.saving.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Entity
@Table(name = "saving_products", schema = "saving")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SavingProduct {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 80)
    private String name;

    @Column(name = "term_months", nullable = false)
    private Integer termMonths;

    @Column(name = "annual_interest_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal annualInterestRate;

    @Column(name = "early_settlement_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal earlySettlementRate;

    @Column(name = "min_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal minAmount;

    @Column(name = "max_amount", precision = 19, scale = 4)
    private BigDecimal maxAmount;

    @Column(name = "multiple_amount", precision = 19, scale = 4)
    private BigDecimal multipleAmount;

    @Column(nullable = false)
    private boolean active;
}

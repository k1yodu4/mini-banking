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
    private BigDecimal annualInterestRate; // e.g. 0.052000 for 5.2%/year

    @Column(name = "early_settlement_rate", nullable = false, precision = 10, scale = 6)
    private BigDecimal earlySettlementRate; // e.g. 0.005000 for 0.5%/year

    @Column(name = "min_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal minAmount;

    @Column(nullable = false)
    private boolean active;
}

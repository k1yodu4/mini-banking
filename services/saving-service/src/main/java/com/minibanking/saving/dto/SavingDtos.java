package com.minibanking.saving.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class SavingDtos {
    private SavingDtos() {
    }

    @Data
    public static class OpenSavingRequest {
        @NotNull(message = "Tài khoản thanh toán nguồn không được để trống")
        private Long sourcePaymentAccountId;

        @NotNull(message = "Vui lòng chọn kỳ hạn tiết kiệm")
        private Long productId;

        @NotNull(message = "Số tiền gửi tiết kiệm không được để trống")
        @DecimalMin(value = "100000.0000", message = "Số tiền gửi tiết kiệm tối thiểu là 100,000 VND")
        private BigDecimal principalAmount;
    }

    @Data
    public static class SettleSavingRequest {
        // Optional destination payment account; defaults to original sourcePaymentAccountId
        private Long destinationPaymentAccountId;

        // Allows testing/demonstrating full maturity interest payout immediately in Lab environment
        private boolean simulateMaturity = true;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenLedgerReq {
        private UUID userId;
        private Long sourcePaymentAccountId;
        private String accountName;
        private BigDecimal principalAmount;
        private BigDecimal annualInterestRate;
        private Integer termMonths;
        private String depositNumber;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenLedgerRes {
        private Long savingAccountId;
        private String savingAccountNumber;
        private String sourcePaymentAccountNumber;
        private UUID transactionId;
        private String referenceCode;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalSettleLedgerReq {
        private UUID userId;
        private Long savingAccountId;
        private Long destinationPaymentAccountId;
        private BigDecimal principalAmount;
        private BigDecimal interestAmount;
        private String depositNumber;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalSettleLedgerRes {
        private UUID transactionId;
        private String referenceCode;
        private BigDecimal totalPaidOut;
        private Instant settledAt;
    }
}

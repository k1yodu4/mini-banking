package com.minibanking.saving.dto;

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
        private BigDecimal principalAmount;
    }

    @Data
    public static class SettleSavingRequest {
        private Long destinationPaymentAccountId;
        private boolean simulateMaturity = false;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenLedgerReq {
        private UUID userId;
        private UUID customerId;
        private Long sourcePaymentAccountId;
        private String accountName;
        private BigDecimal principalAmount;
        private BigDecimal annualInterestRate;
        private Integer termMonths;
        private String depositNumber;
    }

    @Data
    @Builder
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
    public static class InternalCompensateOpenLedgerReq {
        private UUID userId;
        private String depositNumber;
        private String reason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCompensateOpenLedgerRes {
        private String outcome;
        private Long savingAccountId;
        private UUID compensationTransactionId;
        private String compensationReferenceCode;
        private BigDecimal refundedAmount;
        private Instant compensatedAt;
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
        private String stepUpJti;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalSettleLedgerRes {
        private UUID transactionId;
        private String referenceCode;
        private BigDecimal totalPaidOut;
        private Instant settledAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCheckSettleStatusReq {
        private UUID userId;
        private Long savingAccountId;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCheckSettleStatusRes {
        private boolean settled;
        private InternalSettleLedgerRes result;
    }
}

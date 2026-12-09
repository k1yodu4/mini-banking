package com.minibanking.ledger.dto;

import com.minibanking.ledger.entity.*;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class LedgerDtos {
    private LedgerDtos() {
    }

    @Data
    public static class OpenPaymentAccountRequest {
        private UUID userId; // Optional for Customer (uses own), required when Admin opens for customer

        @NotBlank(message = "Tên chủ tài khoản không được để trống")
        private String accountName;
    }

    @Data
    public static class UpdateAccountStatusRequest {
        @NotNull(message = "Trạng thái tài khoản không được để trống")
        private AccountStatus status;
    }

    @Data
    public static class InitialDepositRequest {
        @NotNull(message = "Số tiền khởi tạo không được để trống")
        @DecimalMin(value = "1.0000", message = "Số tiền khởi tạo phải lớn hơn 0")
        private BigDecimal amount;

        private String description;
    }

    @Data
    public static class InternalTransferRequest {
        @NotNull(message = "Tài khoản nguồn không được để trống")
        private Long sourceAccountId;

        @NotBlank(message = "Số tài khoản nhận không được để trống")
        private String destinationAccountNumber;

        @NotNull(message = "Số tiền chuyển không được để trống")
        @DecimalMin(value = "1000.0000", message = "Số tiền chuyển tối thiểu là 1,000 VND")
        private BigDecimal amount;

        @Size(max = 250, message = "Nội dung chuyển tiền tối đa 250 ký tự")
        private String description;
    }

    @Data
    public static class ReverseTransactionRequest {
        @NotBlank(message = "Lý do hoàn tác (đảo bút toán) không được để trống")
        private String reason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AccountLookupResponse {
        private Long id;
        private String accountNumber;
        private String accountName;
        private AccountType accountType;
        private AccountStatus status;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TransactionDetailResponse {
        private Transaction transaction;
        private List<LedgerEntry> entries;
    }

    // Internal DTOs used by saving-service -> core-ledger-service
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenSavingLedgerRequest {
        @NotNull
        private UUID userId;
        @NotNull
        private Long sourcePaymentAccountId;
        @NotBlank
        private String accountName;
        @NotNull
        @DecimalMin(value = "100000.0000")
        private BigDecimal principalAmount;
        @NotNull
        private BigDecimal annualInterestRate;
        @NotNull
        private Integer termMonths;
        private String depositNumber;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenSavingLedgerResponse {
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
    public static class InternalSettleSavingLedgerRequest {
        @NotNull
        private UUID userId;
        @NotNull
        private Long savingAccountId;
        @NotNull
        private Long destinationPaymentAccountId;
        @NotNull
        private BigDecimal principalAmount;
        @NotNull
        private BigDecimal interestAmount;
        private String depositNumber;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalSettleSavingLedgerResponse {
        private UUID transactionId;
        private String referenceCode;
        private BigDecimal totalPaidOut;
        private Instant settledAt;
    }

    // Reconciliation DTOs (FR-16)
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AccountReconciliationItem {
        private Long accountId;
        private String accountNumber;
        private String accountName;
        private AccountType accountType;
        private NormalBalance normalBalance;
        private BigDecimal storedBalance;
        private BigDecimal totalDebit;
        private BigDecimal totalCredit;
        private BigDecimal computedLedgerBalance;
        private BigDecimal discrepancy;
        private boolean matched;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReconciliationReport {
        private Instant checkedAt;
        private BigDecimal systemTotalDebit;
        private BigDecimal systemTotalCredit;
        private boolean systemBalanced;
        private int totalAccountsChecked;
        private int mismatchedAccountsCount;
        private boolean healthy;
        private List<AccountReconciliationItem> accounts;
    }
}

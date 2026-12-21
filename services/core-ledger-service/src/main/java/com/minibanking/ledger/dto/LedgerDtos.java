package com.minibanking.ledger.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.service.IdempotencyIgnore;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class LedgerDtos {
    private LedgerDtos() {
    }

    // --- Account DTOs unified with Customer Master Profile via customerId (Issue 4) ---

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AccountDto {
        private Long id;
        private String accountNumber;
        private UUID userId;
        private UUID customerId;
        private String customerCode;
        private String nationalId;
        private String phone;
        private String email;
        private String accountName;
        private AccountType accountType;
        private NormalBalance normalBalance;
        private AccountStatus status;
        private BigDecimal balance;
        private String currency;
        private BigDecimal interestRate;
        private Integer termMonths;
        private Instant createdAt;

        public static AccountDto from(Account acc, CustomerSummaryDto cust) {
            // Issue 4: For customer accounts, resolve authoritative name & KYC fields from Customer profile via customerId
            String displayName = (acc.getAccountType() != AccountType.SYSTEM && cust != null && cust.getFullName() != null)
                    ? cust.getFullName()
                    : acc.getAccountName();
            return AccountDto.builder()
                    .id(acc.getId())
                    .accountNumber(acc.getAccountNumber())
                    .userId(acc.getUserId())
                    .customerId(cust != null ? cust.getId() : acc.getCustomerId())
                    .customerCode(cust != null ? cust.getCustomerCode() : null)
                    .nationalId(cust != null ? cust.getNationalId() : null)
                    .phone(cust != null ? cust.getPhone() : null)
                    .email(cust != null ? cust.getEmail() : null)
                    .accountName(displayName)
                    .accountType(acc.getAccountType())
                    .normalBalance(acc.getNormalBalance())
                    .status(acc.getStatus())
                    .balance(acc.getBalance())
                    .currency(acc.getCurrency())
                    .interestRate(acc.getInterestRate())
                    .termMonths(acc.getTermMonths())
                    .createdAt(acc.getCreatedAt())
                    .build();
        }
    }

    // --- Dedicated Account Opening Request & Approval DTOs (Issues 1 & 2) ---

    @Data
    public static class SubmitAccountOpeningRequest {
        private AccountType requestedAccountType = AccountType.PAYMENT;
    }

    @Data
    public static class InternalInitialAccountRequest {
        @NotNull
        private UUID userId;
        @NotNull
        private UUID customerId;
        private AccountType requestedAccountType = AccountType.PAYMENT;
    }

    @Data
    public static class RejectAccountOpeningRequest {
        @NotBlank(message = "Bắt buộc nhập lý do từ chối yêu cầu mở tài khoản")
        @Size(max = 350, message = "Lý do từ chối tối đa 350 ký tự")
        private String reason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AccountOpeningRequestDto {
        private Long id;
        private UUID userId;
        private UUID customerId;
        private String customerCode;
        private String fullName;
        private String nationalId;
        private String phone;
        private String email;
        private AccountType requestedAccountType;
        private String status; // PENDING, APPROVED, REJECTED
        private Instant requestedAt;
        private UUID reviewedByUserId;
        private String reviewedByUsername;
        private Instant reviewedAt;
        private String rejectionReason;
        private Long createdAccountId;
        private String createdAccountNumber;

        public static AccountOpeningRequestDto from(AccountOpeningRequest r, CustomerSummaryDto cust) {
            return AccountOpeningRequestDto.builder()
                    .id(r.getId())
                    .userId(r.getUserId())
                    .customerId(r.getCustomerId())
                    .customerCode(cust != null ? cust.getCustomerCode() : null)
                    .fullName(cust != null ? cust.getFullName() : "Khách hàng")
                    .nationalId(cust != null ? cust.getNationalId() : null)
                    .phone(cust != null ? cust.getPhone() : null)
                    .email(cust != null ? cust.getEmail() : null)
                    .requestedAccountType(r.getRequestedAccountType())
                    .status(r.getStatus())
                    .requestedAt(r.getRequestedAt())
                    .reviewedByUserId(r.getReviewedByUserId())
                    .reviewedByUsername(r.getReviewedByUsername())
                    .reviewedAt(r.getReviewedAt())
                    .rejectionReason(r.getRejectionReason())
                    .createdAccountId(r.getCreatedAccountId())
                    .createdAccountNumber(r.getCreatedAccountNumber())
                    .build();
        }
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

    // --- Maker-Checker Adjustment Request DTOs (Issue 8 replacement for Reversal) ---

    @Data
    public static class CreateAdjustmentRequest {
        private UUID referenceTransactionId;

        @NotBlank(message = "Số tài khoản Ghi Nợ điều chỉnh không được để trống")
        private String debitAccountNumber;

        @NotBlank(message = "Số tài khoản Ghi Có điều chỉnh không được để trống")
        private String creditAccountNumber;

        @NotNull(message = "Số tiền điều chỉnh không được để trống")
        @DecimalMin(value = "1.0000", message = "Số tiền điều chỉnh phải lớn hơn 0")
        private BigDecimal amount;

        @NotBlank(message = "Lý do điều chỉnh bắt buộc phải ghi rõ")
        @Size(max = 350)
        private String reason;
    }

    @Data
    public static class ReviewAdjustmentRequest {
        @NotBlank(message = "Ghi chú phê duyệt / lý do từ chối không được để trống")
        @Size(max = 350)
        private String reviewNote;
    }

    // --- Privacy-Safe Lookup & Transaction Detail DTOs (Issue 5: Never expose recipient balance!) ---

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AccountLookupResponse {
        private String accountNumber;
        private String accountName;
        private AccountType accountType;
        private AccountStatus status;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class LedgerEntryResponse {
        private Long id;
        private UUID transactionId;
        private String referenceCode;
        private Long accountId;
        private String accountNumber;
        private EntryType entryType;
        private BigDecimal amount;
        // NULL (omitted from JSON!) whenever requester is a Customer and does NOT own this account (Issue 5!)
        private BigDecimal balanceAfter;
        private String description;
        private Instant createdAt;

        public static LedgerEntryResponse from(LedgerEntry e, boolean isAdmin, Set<Long> ownedAccountIds) {
            boolean canSeeBalance = isAdmin || (ownedAccountIds != null && ownedAccountIds.contains(e.getAccountId()));
            return LedgerEntryResponse.builder()
                    .id(isAdmin ? e.getId() : null)
                    .transactionId(e.getTransactionId())
                    .referenceCode(e.getReferenceCode())
                    .accountId(e.getAccountId())
                    .accountNumber(e.getAccountNumber())
                    .entryType(e.getEntryType())
                    .amount(e.getAmount())
                    .balanceAfter(canSeeBalance ? e.getBalanceAfter() : null)
                    .description(e.getDescription())
                    .createdAt(e.getCreatedAt())
                    .build();
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TransactionDetailResponse {
        private Transaction transaction;
        private List<LedgerEntryResponse> entries;

        public static TransactionDetailResponse of(Transaction tx,
                                                   List<LedgerEntry> rawEntries,
                                                   boolean isAdmin,
                                                   Set<Long> ownedAccountIds) {
            List<LedgerEntryResponse> safeEntries = rawEntries.stream()
                    .map(e -> LedgerEntryResponse.from(e, isAdmin, ownedAccountIds))
                    .toList();
            return TransactionDetailResponse.builder()
                    .transaction(tx)
                    .entries(safeEntries)
                    .build();
        }
    }

    // --- Internal DTOs used by saving-service -> core-ledger-service ---

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalOpenSavingLedgerRequest {
        @NotNull
        private UUID userId;
        private UUID customerId;
        @NotNull
        private Long sourcePaymentAccountId;
        @NotBlank
        @IdempotencyIgnore
        private String accountName;
        @NotNull
        @DecimalMin(value = "10000.0000")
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
    public static class InternalCompensateOpenSavingRequest {
        @NotNull
        private UUID userId;
        private String depositNumber;
        private String reason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCompensateOpenSavingResponse {
        // COMPENSATED | ABORTED_BEFORE_EXECUTION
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
        @IdempotencyIgnore
        private String stepUpJti;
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

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCheckSettleStatusRequest {
        @NotNull
        private UUID userId;
        private Long savingAccountId;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalCheckSettleStatusResponse {
        private boolean settled;
        private InternalSettleSavingLedgerResponse result;
    }

    // --- Grouped Reconciliation DTOs (Issue 7: SYSTEM, PAYMENT, SAVINGS + Grand Total) ---

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AccountReconciliationItem {
        private Long accountId;
        private String accountNumber;
        private String accountName;
        private AccountType accountType;
        private AccountStatus status;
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
    public static class AccountGroupReconciliation {
        private AccountType accountType;
        private String groupLabel;
        private NormalBalance normalBalance;
        private int accountCount;
        private int mismatchedCount;
        private BigDecimal groupTotalDebit;
        private BigDecimal groupTotalCredit;
        private BigDecimal groupStoredBalance;
        private BigDecimal groupComputedBalance;
        private boolean matched;
        private List<AccountReconciliationItem> accounts;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReconciliationReport {
        private Instant checkedAt;
        private BigDecimal systemTotalDebit;
        private BigDecimal systemTotalCredit;
        private BigDecimal totalSystemAssetExpenseBalance;
        private BigDecimal totalCustomerLiabilityBalance;
        private boolean systemBalanced;
        private int totalAccountsChecked;
        private int mismatchedAccountsCount;
        private boolean healthy;
        private List<AccountGroupReconciliation> groups;
        private List<AccountReconciliationItem> accounts;
    }
}

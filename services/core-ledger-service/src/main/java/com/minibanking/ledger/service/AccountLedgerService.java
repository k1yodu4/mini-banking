package com.minibanking.ledger.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtClaims;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.*;
import com.minibanking.ledger.service.LedgerPostingEngine.PostedResult;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import jakarta.persistence.criteria.Predicate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Service
public class AccountLedgerService {

    private final AccountRepository accountRepository;
    private final AccountOpeningRequestRepository requestRepository;
    private final AdjustmentRequestRepository adjustmentRepository;
    private final ConsumedStepUpTokenRepository stepUpTokenRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final LedgerPostingEngine postingEngine;
    private final IdempotencyService idempotencyService;
    private final CustomerDirectoryClient customerClient;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;

    public AccountLedgerService(AccountRepository accountRepository,
                                AccountOpeningRequestRepository requestRepository,
                                AdjustmentRequestRepository adjustmentRepository,
                                ConsumedStepUpTokenRepository stepUpTokenRepository,
                                TransactionRepository transactionRepository,
                                LedgerEntryRepository ledgerEntryRepository,
                                LedgerPostingEngine postingEngine,
                                IdempotencyService idempotencyService,
                                CustomerDirectoryClient customerClient,
                                JwtUtil jwtUtil,
                                AuditClient auditClient) {
        this.accountRepository = accountRepository;
        this.requestRepository = requestRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.stepUpTokenRepository = stepUpTokenRepository;
        this.transactionRepository = transactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.postingEngine = postingEngine;
        this.idempotencyService = idempotencyService;
        this.customerClient = customerClient;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
    }

    // =========================================================================
    // Issues 1 & 2: Account Opening Request & Admin Approval Workflow
    // =========================================================================

    @Transactional
    public AccountOpeningRequestDto submitAccountOpeningRequest(SubmitAccountOpeningRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        CustomerSummaryDto cust = resolveRequiredCustomerProfile(principal.getUserId(), principal.getCustomerId());
        AccountType requestedType = (req != null && req.getRequestedAccountType() != null)
                ? req.getRequestedAccountType()
                : AccountType.PAYMENT;

        if (requestedType != AccountType.PAYMENT) {
            throw BusinessException.badRequest("INVALID_REQUEST_TYPE",
                    "Yêu cầu mở tài khoản chuẩn chỉ áp dụng cho Tài khoản Thanh toán (PAYMENT). Sổ tiết kiệm mở tại mục Tiết kiệm.");
        }

        return createPendingOpeningRequestInternal(principal.getUserId(), cust, requestedType);
    }

    public UUID internalResolveUserIdByAccountNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return null;
        }
        return accountRepository.findByAccountNumber(accountNumber.trim())
                .filter(acc -> acc.getAccountType() != AccountType.SYSTEM && acc.getUserId() != null)
                .map(Account::getUserId)
                .orElse(null);
    }

    @Transactional
    public AccountOpeningRequestDto internalCreateInitialRequest(InternalInitialAccountRequest req) {
        CustomerSummaryDto cust = customerClient.findByCustomerId(req.getCustomerId());
        AccountType type = req.getRequestedAccountType() != null ? req.getRequestedAccountType() : AccountType.PAYMENT;
        UUID customerId = cust != null ? cust.getId() : req.getCustomerId();
        if (customerId == null) {
            throw BusinessException.badRequest("KYC_PROFILE_REQUIRED",
                    "Vui lòng hoàn tất hồ sơ định danh khách hàng (KYC) trước khi mở tài khoản");
        }

        if (accountRepository.existsByCustomerIdAndAccountTypeAndStatusIn(
                customerId, type, List.of(AccountStatus.ACTIVE, AccountStatus.FROZEN))) {
            throw BusinessException.conflict("ACCOUNT_ALREADY_EXISTS", "Tài khoản đã tồn tại");
        }

        String holderName = cust != null && cust.getFullName() != null
                ? normalizeAccountName(cust.getFullName())
                : "CUSTOMER";

        Account created = Account.builder()
                .accountNumber(generateUniqueAccountNumber("1902"))
                .userId(req.getUserId())
                .customerId(customerId)
                .accountName(holderName)
                .accountType(type)
                .normalBalance(NormalBalance.CREDIT)
                .status(AccountStatus.ACTIVE)
                .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                .currency("VND")
                .build();
        created = accountRepository.saveAndFlush(created);

        AccountOpeningRequest entity = AccountOpeningRequest.builder()
                .userId(req.getUserId())
                .customerId(customerId)
                .requestedAccountType(type)
                .status("APPROVED")
                .reviewedByUsername("AUTO_PHONE_OTP")
                .reviewedAt(Instant.now())
                .createdAccountId(created.getId())
                .createdAccountNumber(created.getAccountNumber())
                .build();
        entity = requestRepository.saveAndFlush(entity);

        AccountOpeningRequestDto dto = AccountOpeningRequestDto.from(entity, cust);
        auditClient.logAction("ACCOUNT_AUTO_OPENED_OTP", "ACCOUNT", String.valueOf(created.getId()),
                null, dto,
                "Tự động mở và kích hoạt TK " + created.getAccountNumber() + " sau khi xác minh OTP điện thoại");
        return dto;
    }

    private AccountOpeningRequestDto createPendingOpeningRequestInternal(
            UUID userId, CustomerSummaryDto cust, AccountType requestedType) {
        UUID customerId = cust != null ? cust.getId() : null;
        if (customerId == null) {
            throw BusinessException.badRequest("KYC_PROFILE_REQUIRED",
                    "Vui lòng hoàn tất hồ sơ định danh khách hàng (KYC) trước khi gửi yêu cầu mở tài khoản");
        }

        // Pre-check 1: Does customer already have an ACTIVE or FROZEN PAYMENT account?
        if (accountRepository.existsByCustomerIdAndAccountTypeAndStatusIn(
                customerId, requestedType, List.of(AccountStatus.ACTIVE, AccountStatus.FROZEN))) {
            throw BusinessException.conflict("ACCOUNT_ALREADY_EXISTS", "Tài khoản đã tồn tại");
        }

        // Pre-check 2: Does customer already have a PENDING request?
        if (requestRepository.existsByCustomerIdAndRequestedAccountTypeAndStatus(customerId, requestedType, "PENDING")) {
            throw BusinessException.conflict("REQUEST_ALREADY_PENDING", "Yêu cầu đang chờ duyệt");
        }

        try {
            AccountOpeningRequest entity = AccountOpeningRequest.builder()
                    .userId(userId)
                    .customerId(customerId)
                    .requestedAccountType(requestedType)
                    .status("PENDING")
                    .requestedAt(Instant.now())
                    .build();
            entity = requestRepository.saveAndFlush(entity);

            auditClient.logAction("ACCOUNT_REQUEST_SUBMITTED", "ACCOUNT_REQUEST", String.valueOf(entity.getId()),
                    null, entity, "Khách hàng gửi yêu cầu mở tài khoản " + requestedType);
            return AccountOpeningRequestDto.from(entity, cust);
        } catch (DataIntegrityViolationException dive) {
            // Issue 2: Atomic PostgreSQL unique index intercepted concurrent duplicate request
            throw BusinessException.conflict("REQUEST_ALREADY_PENDING", "Yêu cầu đang chờ duyệt");
        }
    }

    public List<AccountOpeningRequestDto> listMyAccountRequests() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        List<AccountOpeningRequest> list = requestRepository.findByUserIdOrderByRequestedAtDesc(principal.getUserId());
        CustomerSummaryDto cust = customerClient.findByUserId(principal.getUserId());
        return list.stream().map(r -> AccountOpeningRequestDto.from(r, cust)).toList();
    }

    public List<AccountOpeningRequestDto> adminListAccountRequests(String status) {
        // Issue 1: Strict backend permission check
        SecurityContext.requireAdmin();

        List<AccountOpeningRequest> list = (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status))
                ? requestRepository.findByStatusOrderByRequestedAtAsc(status.trim().toUpperCase())
                : requestRepository.findAllByOrderByRequestedAtDesc();

        Map<UUID, CustomerSummaryDto> custMap = customerClient.batchByCustomerIds(
                list.stream().map(AccountOpeningRequest::getCustomerId).toList()
        );
        return list.stream()
                .map(r -> AccountOpeningRequestDto.from(r, custMap.get(r.getCustomerId())))
                .toList();
    }

    @Transactional
    public AccountOpeningRequestDto adminApproveAccountRequest(Long requestId) {
        // Issue 1: Strict backend RBAC check
        UserPrincipal admin = SecurityContext.requireAdmin();

        // Issue 2: Pessimistic lock on request row so double-click / concurrent clicks cannot approve twice!
        AccountOpeningRequest req = requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy yêu cầu mở tài khoản"));

        if (!"PENDING".equals(req.getStatus())) {
            throw BusinessException.conflict("REQUEST_ALREADY_PROCESSED",
                    "Yêu cầu này đã được xử lý trước đó (Trạng thái: " + req.getStatus() + ")");
        }

        if (accountRepository.existsByCustomerIdAndAccountTypeAndStatusIn(
                req.getCustomerId(), req.getRequestedAccountType(),
                List.of(AccountStatus.ACTIVE, AccountStatus.FROZEN))) {
            throw BusinessException.conflict("ACCOUNT_ALREADY_EXISTS", "Tài khoản đã tồn tại");
        }

        CustomerSummaryDto cust = customerClient.findByCustomerId(req.getCustomerId());
        String holderName = cust != null && cust.getFullName() != null
                ? normalizeAccountName(cust.getFullName())
                : "CUSTOMER";

        Account created;
        try {
            created = Account.builder()
                    .accountNumber(generateUniqueAccountNumber("1902"))
                    .userId(req.getUserId())
                    .customerId(req.getCustomerId())
                    .accountName(holderName)
                    .accountType(req.getRequestedAccountType())
                    .normalBalance(NormalBalance.CREDIT)
                    .status(AccountStatus.ACTIVE)
                    .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                    .currency("VND")
                    .build();
            created = accountRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException dive) {
            throw BusinessException.conflict("ACCOUNT_ALREADY_EXISTS", "Tài khoản đã tồn tại");
        }

        req.setStatus("APPROVED");
        req.setReviewedByUserId(admin.getUserId());
        req.setReviewedByUsername(admin.getUsername());
        req.setReviewedAt(Instant.now());
        req.setCreatedAccountId(created.getId());
        req.setCreatedAccountNumber(created.getAccountNumber());
        requestRepository.saveAndFlush(req);

        AccountOpeningRequestDto dto = AccountOpeningRequestDto.from(req, cust);
        auditClient.logAction("ACCOUNT_REQUEST_APPROVED", "ACCOUNT_REQUEST", String.valueOf(req.getId()),
                Map.of("status", "PENDING"), dto,
                "Admin " + admin.getUsername() + " duyệt mở TK " + created.getAccountNumber());
        return dto;
    }

    @Transactional
    public AccountOpeningRequestDto adminRejectAccountRequest(Long requestId, RejectAccountOpeningRequest body) {
        UserPrincipal admin = SecurityContext.requireAdmin();

        AccountOpeningRequest req = requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy yêu cầu mở tài khoản"));

        if (!"PENDING".equals(req.getStatus())) {
            throw BusinessException.conflict("REQUEST_ALREADY_PROCESSED",
                    "Yêu cầu này đã được xử lý trước đó (Trạng thái: " + req.getStatus() + ")");
        }

        req.setStatus("REJECTED");
        req.setReviewedByUserId(admin.getUserId());
        req.setReviewedByUsername(admin.getUsername());
        req.setReviewedAt(Instant.now());
        req.setRejectionReason(body.getReason().trim());
        requestRepository.saveAndFlush(req);

        CustomerSummaryDto cust = customerClient.findByCustomerId(req.getCustomerId());
        AccountOpeningRequestDto dto = AccountOpeningRequestDto.from(req, cust);
        auditClient.logAction("ACCOUNT_REQUEST_REJECTED", "ACCOUNT_REQUEST", String.valueOf(req.getId()),
                Map.of("status", "PENDING"), dto,
                "Admin " + admin.getUsername() + " từ chối yêu cầu mở TK. Lý do: " + req.getRejectionReason());
        return dto;
    }

    // =========================================================================
    // Issues 3 & 4: Account Listing (Active Only, Soft-Close) & Master Customer Sync
    // =========================================================================

    public List<AccountDto> listAccounts(boolean includeSystem) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        List<Account> raw;
        if (principal.isAdmin()) {
            // Issue 3: Closed accounts disappear from active management lists!
            raw = includeSystem
                    ? accountRepository.findByStatusNotOrderByIdAsc(AccountStatus.CLOSED)
                    : accountRepository.findByAccountTypeNotAndStatusNotOrderByIdDesc(AccountType.SYSTEM, AccountStatus.CLOSED);
        } else {
            raw = accountRepository.findByUserIdAndStatusNotOrderByIdAsc(principal.getUserId(), AccountStatus.CLOSED);
        }

        return enrichAccountsWithMasterCustomer(raw);
    }

    public Account getAccountEntityWithAccessCheck(Long id) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Account account = accountRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản"));
        if (!principal.isAdmin() && !principal.getUserId().equals(account.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền truy cập tài khoản này (NFR 2.5)");
        }
        return account;
    }

    public AccountDto getAccountDtoById(Long id) {
        Account acc = getAccountEntityWithAccessCheck(id);
        CustomerSummaryDto cust = resolveCustomerForAccount(acc);
        return AccountDto.from(acc, cust);
    }

    public AccountLookupResponse lookupByAccountNumber(String accountNumber) {
        SecurityContext.requireAuthenticated();
        Account acc = accountRepository.findByAccountNumber(accountNumber.trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy số tài khoản " + accountNumber));
        // Issue 3: Closed accounts disappear from lookup & cannot transact!
        if (acc.getAccountType() == AccountType.SYSTEM || acc.getStatus() == AccountStatus.CLOSED) {
            throw BusinessException.notFound("Số tài khoản không tồn tại hoặc đã đóng");
        }
        CustomerSummaryDto cust = resolveCustomerForAccount(acc);
        String holderName = (cust != null && cust.getFullName() != null) ? cust.getFullName() : acc.getAccountName();

        // Issue 5: Never return balance in lookup response!
        return AccountLookupResponse.builder()
                .accountNumber(acc.getAccountNumber())
                .accountName(holderName)
                .accountType(acc.getAccountType())
                .status(acc.getStatus())
                .build();
    }

    @Transactional
    public AccountDto updateAccountStatus(Long accountId, UpdateAccountStatusRequest req) {
        SecurityContext.requireAdmin();
        Account acc = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản"));

        if (acc.getAccountType() == AccountType.SYSTEM) {
            throw BusinessException.badRequest("CANNOT_MODIFY_SYSTEM_ACCOUNT", "Không thể khóa/đóng tài khoản hệ thống");
        }
        if (acc.getStatus() == AccountStatus.CLOSED) {
            throw BusinessException.badRequest("ACCOUNT_ALREADY_CLOSED",
                    "Tài khoản đã đóng vĩnh viễn, không thể thay đổi trạng thái");
        }

        // Issue 3: Strict soft-close rules (balance == 0 AND zero PENDING transactions)
        if (req.getStatus() == AccountStatus.CLOSED) {
            if (acc.getBalance().compareTo(BigDecimal.ZERO) != 0) {
                throw BusinessException.badRequest("NON_ZERO_BALANCE",
                        "Chỉ được đóng tài khoản khi số dư bằng 0 VND (Số dư hiện tại: "
                                + acc.getBalance().stripTrailingZeros().toPlainString() + " VND)");
            }
            if (transactionRepository.existsByAccountAndStatus(acc.getId(), TransactionStatus.PENDING)) {
                throw BusinessException.badRequest("HAS_PENDING_TRANSACTIONS",
                        "Không thể đóng tài khoản khi vẫn còn giao dịch đang xử lý (PENDING)");
            }
            acc.setClosedAt(Instant.now());
        }

        Map<String, Object> oldSnap = Map.of("accountNumber", acc.getAccountNumber(), "status", acc.getStatus());
        acc.setStatus(req.getStatus());
        accountRepository.save(acc);

        Map<String, Object> newSnap = Map.of("accountNumber", acc.getAccountNumber(), "status", acc.getStatus());
        auditClient.logAction("ACCOUNT_STATUS_CHANGED", "ACCOUNT", acc.getAccountNumber(),
                oldSnap, newSnap, "Chuyển trạng thái tài khoản " + acc.getAccountNumber() + " sang " + req.getStatus());

        return AccountDto.from(acc, resolveCustomerForAccount(acc));
    }

    // =========================================================================
    // Financial Posting: Initial Balance, Internal Transfer (Issue 5 Privacy + Issue 10 Single-Use OTP)
    // =========================================================================

    @Transactional
    public TransactionDetailResponse fundInitialBalance(Long accountId,
                                                        String idempotencyKey,
                                                        InitialDepositRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                admin.getUserId().toString(),
                "INITIAL_DEPOSIT:" + accountId,
                req,
                TransactionDetailResponse.class,
                () -> {
                    Long cashVaultId = getSystemAccountId(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER);
                    Map<Long, Account> locked = lockAccountsInAscendingOrder(
                            Map.of(
                                    accountId, "Không tìm thấy tài khoản nhận",
                                    cashVaultId, "System account missing: " + LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER
                            )
                    );
                    Account target = locked.get(accountId);
                    Account cashVault = locked.get(cashVaultId);

                    if (target.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_ACCOUNT_TYPE",
                                "Chỉ được khởi tạo số dư vào tài khoản thanh toán (PAYMENT)");
                    }
                    String desc = (req.getDescription() != null && !req.getDescription().isBlank())
                            ? req.getDescription().trim()
                            : "Khởi tạo số dư tài khoản " + target.getAccountNumber();

                    PostedResult posted = postingEngine.postDoubleEntry(
                            TransactionType.INITIAL_DEPOSIT,
                            cashVault.getId(),
                            target.getId(),
                            req.getAmount(),
                            desc,
                            idempotencyKey,
                            admin.getUsername(),
                            null,
                            List.of(
                                    PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                            .amount(req.getAmount()).description(desc).build(),
                                    PostingLeg.builder().accountId(target.getId()).entryType(EntryType.CREDIT)
                                            .amount(req.getAmount()).description(desc).build()
                            )
                    );

                    auditClient.logAction("INITIAL_BALANCE_FUNDED", "TRANSACTION",
                            posted.transaction().getReferenceCode(),
                            null, posted.transaction(),
                            "Khởi tạo số dư " + req.getAmount() + " VND cho TK " + target.getAccountNumber());

                    return TransactionDetailResponse.of(posted.transaction(), posted.entries(), true, Set.of());
                }
        );
    }

    @Transactional
    public TransactionDetailResponse internalTransfer(String idempotencyKey,
                                                      String stepUpToken,
                                                      InternalTransferRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();

        return idempotencyService.executeIdempotent(
                idempotencyKey,
                principal.getUserId().toString(),
                "INTERNAL_TRANSFER",
                req,
                TransactionDetailResponse.class,
                () -> {
                    // FR-04 & Issue 10: Verify and consume Step-Up OTP token strictly ONCE
                    JwtClaims otpClaims = jwtUtil.verifyStepUpToken(stepUpToken, principal.getUserId(), "TRANSFER");
                    consumeStepUpJtiOnce(otpClaims.getJti(), principal.getUserId(), "TRANSFER");

                    // Resolve destination account ID via scalar projection (does NOT populate Hibernate L1 Cache unlocked!)
                    Long destAccountId = resolveAccountIdByNumber(req.getDestinationAccountNumber().trim())
                            .orElseThrow(() -> BusinessException.notFound(
                                    "Không tìm thấy tài khoản người nhận " + req.getDestinationAccountNumber()));

                    if (req.getSourceAccountId().equals(destAccountId)) {
                        // Still verify source exists & belongs to user before reporting SAME_ACCOUNT_TRANSFER
                        Account selfAcc = accountRepository.findByIdForUpdate(req.getSourceAccountId())
                                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản nguồn"));
                        if (!principal.getUserId().equals(selfAcc.getUserId())) {
                            throw BusinessException.forbidden("Bạn không sở hữu tài khoản nguồn này (NFR 2.5)");
                        }
                        throw BusinessException.badRequest("SAME_ACCOUNT_TRANSFER",
                                "Tài khoản nguồn và tài khoản nhận không được trùng nhau");
                    }

                    // Lock both accounts in strictly ascending ID order from the very first entity read!
                    Map<Long, Account> locked = lockAccountsInAscendingOrder(
                            Map.of(
                                    req.getSourceAccountId(), "Không tìm thấy tài khoản nguồn",
                                    destAccountId, "Không tìm thấy tài khoản người nhận " + req.getDestinationAccountNumber()
                            )
                    );
                    Account source = locked.get(req.getSourceAccountId());
                    Account dest = locked.get(destAccountId);

                    if (!principal.getUserId().equals(source.getUserId())) {
                        throw BusinessException.forbidden("Bạn không sở hữu tài khoản nguồn này (NFR 2.5)");
                    }
                    if (source.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_SOURCE_ACCOUNT",
                                "Chỉ được chuyển tiền từ Tài khoản Thanh toán (PAYMENT)");
                    }
                    if (dest.getStatus() == AccountStatus.CLOSED) {
                        throw BusinessException.badRequest("ACCOUNT_CLOSED",
                                "Tài khoản người nhận đã đóng, không thể nhận tiền");
                    }
                    if (dest.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_DESTINATION_ACCOUNT",
                                "Tài khoản nhận phải là Tài khoản Thanh toán (PAYMENT)");
                    }

                    String desc = (req.getDescription() != null && !req.getDescription().isBlank())
                            ? req.getDescription().trim()
                            : source.getAccountName() + " chuyen tien";

                    PostedResult posted = postingEngine.postDoubleEntry(
                            TransactionType.INTERNAL_TRANSFER,
                            source.getId(),
                            dest.getId(),
                            req.getAmount(),
                            desc,
                            idempotencyKey,
                            principal.getUsername(),
                            null,
                            List.of(
                                    PostingLeg.builder().accountId(source.getId()).entryType(EntryType.DEBIT)
                                            .amount(req.getAmount()).description("Chuyển tới " + dest.getAccountNumber() + ": " + desc).build(),
                                    PostingLeg.builder().accountId(dest.getId()).entryType(EntryType.CREDIT)
                                            .amount(req.getAmount()).description("Nhận từ " + source.getAccountNumber() + ": " + desc).build()
                            )
                    );

                    auditClient.logAction("INTERNAL_TRANSFER", "TRANSACTION",
                            posted.transaction().getReferenceCode(),
                            null, posted.transaction(),
                            "Chuyển tiền nội bộ " + req.getAmount() + " VND từ " + source.getAccountNumber() + " sang " + dest.getAccountNumber());

                    // Issue 5: Strip recipient balanceAfter from API response! Only sender's own accounts retain balanceAfter.
                    Set<Long> myAccountIds = accountRepository.findByUserIdOrderByIdAsc(principal.getUserId())
                            .stream().map(Account::getId).collect(Collectors.toSet());
                    return TransactionDetailResponse.of(
                            posted.transaction(), posted.entries(), false, myAccountIds);
                }
        );
    }

    // =========================================================================
    // Issue 8: Maker-Checker Adjustment Entry Workflow (replaces Reversal!)
    // =========================================================================

    public List<AdjustmentRequest> listAdjustments(String status) {
        SecurityContext.requireAdmin();
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            return adjustmentRepository.findByStatusOrderByCreatedAtDesc(status.trim().toUpperCase());
        }
        return adjustmentRepository.findAllByOrderByCreatedAtDesc();
    }

    @Transactional
    public AdjustmentRequest createAdjustmentRequest(CreateAdjustmentRequest req) {
        UserPrincipal maker = SecurityContext.requireAdmin();

        Account debitAcc = accountRepository.findByAccountNumber(req.getDebitAccountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy TK Ghi Nợ " + req.getDebitAccountNumber()));
        Account creditAcc = accountRepository.findByAccountNumber(req.getCreditAccountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy TK Ghi Có " + req.getCreditAccountNumber()));

        if (debitAcc.getId().equals(creditAcc.getId())) {
            throw BusinessException.badRequest("SAME_ACCOUNT", "Tài khoản Ghi Nợ và Ghi Có không được trùng nhau");
        }
        if (debitAcc.getStatus() != AccountStatus.ACTIVE || creditAcc.getStatus() != AccountStatus.ACTIVE) {
            throw BusinessException.badRequest("INACTIVE_ACCOUNT",
                    "Cả 2 tài khoản trong bút toán điều chỉnh phải ở trạng thái ACTIVE");
        }

        String refCode = null;
        if (req.getReferenceTransactionId() != null) {
            Transaction refTx = transactionRepository.findById(req.getReferenceTransactionId())
                    .orElseThrow(() -> BusinessException.notFound("Không tìm thấy giao dịch tham chiếu"));
            refCode = refTx.getReferenceCode();
        }

        AdjustmentRequest entity = AdjustmentRequest.builder()
                .referenceTransactionId(req.getReferenceTransactionId())
                .referenceTransactionCode(refCode)
                .debitAccountId(debitAcc.getId())
                .debitAccountNumber(debitAcc.getAccountNumber())
                .creditAccountId(creditAcc.getId())
                .creditAccountNumber(creditAcc.getAccountNumber())
                .amount(req.getAmount())
                .reason(req.getReason().trim())
                .status("PENDING")
                .createdByUserId(maker.getUserId())
                .createdByUsername(maker.getUsername())
                .build();
        entity = adjustmentRepository.save(entity);

        auditClient.logAction("ADJUSTMENT_REQUEST_CREATED", "ADJUSTMENT_REQUEST", String.valueOf(entity.getId()),
                null, entity, "Lập đề xuất bút toán điều chỉnh " + req.getAmount() + " VND: " + entity.getReason());
        return entity;
    }

    @Transactional
    public AdjustmentRequest approveAdjustmentRequest(Long id, String idempotencyKey, ReviewAdjustmentRequest body) {
        UserPrincipal checker = SecurityContext.requireAdmin();

        return idempotencyService.executeIdempotent(
                idempotencyKey,
                checker.getUserId().toString(),
                "APPROVE_ADJUSTMENT:" + id,
                body,
                AdjustmentRequest.class,
                () -> {
                    AdjustmentRequest adj = adjustmentRepository.findByIdForUpdate(id)
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy yêu cầu bút toán điều chỉnh"));

                    if (!"PENDING".equals(adj.getStatus())) {
                        throw BusinessException.conflict("ALREADY_REVIEWED",
                                "Yêu cầu điều chỉnh này đã được xử lý trước đó");
                    }
                    // 4-Eyes Maker-Checker enforcement!
                    if (adj.getCreatedByUserId().equals(checker.getUserId())) {
                        throw BusinessException.forbidden(
                                "Nguyên tắc Maker-Checker: Người duyệt bút toán điều chỉnh phải khác người lập phiếu (Vui lòng đăng nhập tài khoản kiểm soát viên 'approver' để duyệt)");
                    }

                    String desc = "Bút toán điều chỉnh #" + adj.getId()
                            + (adj.getReferenceTransactionCode() != null ? " (Ref: " + adj.getReferenceTransactionCode() + ")" : "")
                            + ": " + adj.getReason();

                    PostedResult posted = postingEngine.postDoubleEntry(
                            TransactionType.ADJUSTMENT,
                            adj.getDebitAccountId(),
                            adj.getCreditAccountId(),
                            adj.getAmount(),
                            desc,
                            idempotencyKey,
                            checker.getUsername(),
                            adj.getReferenceTransactionId(),
                            List.of(
                                    PostingLeg.builder().accountId(adj.getDebitAccountId()).entryType(EntryType.DEBIT)
                                            .amount(adj.getAmount()).description(desc).build(),
                                    PostingLeg.builder().accountId(adj.getCreditAccountId()).entryType(EntryType.CREDIT)
                                            .amount(adj.getAmount()).description(desc).build()
                            )
                    );

                    adj.setStatus("APPROVED");
                    adj.setReviewedByUserId(checker.getUserId());
                    adj.setReviewedByUsername(checker.getUsername());
                    adj.setReviewedAt(Instant.now());
                    adj.setReviewNote(body.getReviewNote().trim());
                    adj.setAdjustmentTransactionId(posted.transaction().getId());
                    adj.setAdjustmentTransactionCode(posted.transaction().getReferenceCode());
                    adjustmentRepository.save(adj);

                    auditClient.logAction("ADJUSTMENT_APPROVED", "ADJUSTMENT_REQUEST", String.valueOf(adj.getId()),
                            Map.of("status", "PENDING"), adj,
                            "Kiểm soát viên " + checker.getUsername() + " duyệt bút toán điều chỉnh " + posted.transaction().getReferenceCode());
                    return adj;
                }
        );
    }

    @Transactional
    public AdjustmentRequest rejectAdjustmentRequest(Long id, ReviewAdjustmentRequest body) {
        UserPrincipal checker = SecurityContext.requireAdmin();
        AdjustmentRequest adj = adjustmentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy yêu cầu bút toán điều chỉnh"));
        if (!"PENDING".equals(adj.getStatus())) {
            throw BusinessException.conflict("ALREADY_REVIEWED", "Yêu cầu điều chỉnh này đã được xử lý trước đó");
        }
        adj.setStatus("REJECTED");
        adj.setReviewedByUserId(checker.getUserId());
        adj.setReviewedByUsername(checker.getUsername());
        adj.setReviewedAt(Instant.now());
        adj.setReviewNote(body.getReviewNote().trim());
        adjustmentRepository.save(adj);

        auditClient.logAction("ADJUSTMENT_REJECTED", "ADJUSTMENT_REQUEST", String.valueOf(adj.getId()),
                Map.of("status", "PENDING"), adj,
                "Từ chối bút toán điều chỉnh #" + adj.getId() + ": " + adj.getReviewNote());
        return adj;
    }

    // =========================================================================
    // Internal Atomic Hooks for saving-service (FR-06, FR-11, NFR 2.1)
    // =========================================================================

    @Transactional
    public InternalOpenSavingLedgerResponse internalOpenAndFundSaving(String idempotencyKey,
                                                                      InternalOpenSavingLedgerRequest req) {
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                req.getUserId().toString(),
                "INTERNAL_SAVING_OPEN",
                req,
                InternalOpenSavingLedgerResponse.class,
                () -> {
                    // Lock sourcePayment with PESSIMISTIC_WRITE from the very first read (prevents stale L1 cache Double-Spend!)
                    Account sourcePayment = accountRepository.findByIdForUpdate(req.getSourcePaymentAccountId())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản thanh toán nguồn"));
                    if (!req.getUserId().equals(sourcePayment.getUserId())) {
                        throw BusinessException.forbidden("Tài khoản thanh toán không thuộc sở hữu của khách hàng");
                    }
                    if (sourcePayment.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_SOURCE_ACCOUNT",
                                "Chỉ được trích tiền gửi tiết kiệm từ Tài khoản Thanh toán");
                    }
                    if (sourcePayment.getStatus() != AccountStatus.ACTIVE) {
                        throw BusinessException.badRequest("INACTIVE_SOURCE_ACCOUNT",
                                "Tài khoản thanh toán nguồn đang ở trạng thái " + sourcePayment.getStatus());
                    }

                    Account savingAcc = Account.builder()
                            .accountNumber(generateUniqueAccountNumber("2902"))
                            .userId(req.getUserId())
                            .customerId(sourcePayment.getCustomerId() != null ? sourcePayment.getCustomerId() : req.getCustomerId())
                            .accountName(sourcePayment.getAccountName())
                            .accountType(AccountType.SAVINGS)
                            .normalBalance(NormalBalance.CREDIT)
                            .status(AccountStatus.ACTIVE)
                            .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                            .currency("VND")
                            .interestRate(req.getAnnualInterestRate())
                            .termMonths(req.getTermMonths())
                            .build();
                    savingAcc = accountRepository.saveAndFlush(savingAcc);

                    String desc = "Gửi tiết kiệm sổ " + req.getDepositNumber() + " (" + req.getTermMonths() + " tháng)";
                    PostedResult posted = postingEngine.postDoubleEntry(
                            TransactionType.SAVING_DEPOSIT,
                            sourcePayment.getId(),
                            savingAcc.getId(),
                            req.getPrincipalAmount(),
                            desc,
                            idempotencyKey,
                            req.getUserId().toString(),
                            null,
                            List.of(
                                    PostingLeg.builder().accountId(sourcePayment.getId()).entryType(EntryType.DEBIT)
                                            .amount(req.getPrincipalAmount()).description(desc).build(),
                                    PostingLeg.builder().accountId(savingAcc.getId()).entryType(EntryType.CREDIT)
                                            .amount(req.getPrincipalAmount()).description(desc).build()
                            )
                    );

                    return InternalOpenSavingLedgerResponse.builder()
                            .savingAccountId(savingAcc.getId())
                            .savingAccountNumber(savingAcc.getAccountNumber())
                            .sourcePaymentAccountNumber(sourcePayment.getAccountNumber())
                            .transactionId(posted.transaction().getId())
                            .referenceCode(posted.transaction().getReferenceCode())
                            .build();
                }
        );
    }

    @Transactional
    public InternalCompensateOpenSavingResponse internalCompensateOpenSaving(String openIdempotencyKey,
                                                                             InternalCompensateOpenSavingRequest req) {
        if (openIdempotencyKey == null || openIdempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu Idempotency-Key của giao dịch mở sổ cần bù trừ");
        }
        String cleanOpenKey = openIdempotencyKey.trim();
        String actorId = req.getUserId().toString();
        String compKey = "COMPENSATE:" + cleanOpenKey;

        Optional<IdempotencyRecord> openRecOpt = idempotencyService.findRecordLocked(cleanOpenKey, actorId);
        if (openRecOpt.isEmpty()) {
            // Original /savings/open never committed (and cannot race thanks to transactional advisory lock).
            // Write an ABORTED tombstone so any late-arriving packet for this openIdempotencyKey is rejected.
            InternalCompensateOpenSavingResponse tombstoneRes = InternalCompensateOpenSavingResponse.builder()
                    .outcome("ABORTED_BEFORE_EXECUTION")
                    .compensatedAt(Instant.now())
                    .build();
            idempotencyService.saveRecord(cleanOpenKey, actorId, "INTERNAL_SAVING_OPEN",
                    "ABORTED", tombstoneRes, IdempotencyService.STATUS_ABORTED);
            return tombstoneRes;
        }

        IdempotencyRecord openRec = openRecOpt.get();
        if (IdempotencyService.STATUS_ABORTED.equals(openRec.getStatus())) {
            return InternalCompensateOpenSavingResponse.builder()
                    .outcome("ABORTED_BEFORE_EXECUTION")
                    .compensatedAt(openRec.getCreatedAt())
                    .build();
        }
        if (IdempotencyService.STATUS_COMPENSATED.equals(openRec.getStatus())) {
            Optional<IdempotencyRecord> compRecOpt = idempotencyService.findRecordLocked(compKey, actorId);
            if (compRecOpt.isPresent()) {
                return idempotencyService.deserializeResponse(
                        compRecOpt.get().getResponseBody(), InternalCompensateOpenSavingResponse.class);
            }
            return InternalCompensateOpenSavingResponse.builder()
                    .outcome("COMPENSATED")
                    .compensatedAt(Instant.now())
                    .build();
        }

        InternalOpenSavingLedgerResponse openRes = idempotencyService.deserializeResponse(
                openRec.getResponseBody(), InternalOpenSavingLedgerResponse.class);
        Transaction openTx = transactionRepository.findById(openRes.getTransactionId())
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy giao dịch mở sổ gốc " + openRes.getTransactionId()));

        Long savingAccId = openRes.getSavingAccountId();
        Long sourceAccId = openTx.getSourceAccountId();

        // Lock both accounts in strictly ascending ID order (NFR 2.2) to prevent deadlocks & stale L1 cache
        List<Long> orderedIds = java.util.stream.Stream.of(savingAccId, sourceAccId).distinct().sorted().toList();
        for (Long id : orderedIds) {
            accountRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản ID=" + id));
        }

        Account lockedSaving = accountRepository.findByIdForUpdate(savingAccId).orElseThrow();
        if (lockedSaving.getStatus() == AccountStatus.CLOSED
                && lockedSaving.getBalance().compareTo(BigDecimal.ZERO) == 0) {
            InternalCompensateOpenSavingResponse alreadyClosedRes = InternalCompensateOpenSavingResponse.builder()
                    .outcome("COMPENSATED")
                    .savingAccountId(savingAccId)
                    .refundedAmount(openTx.getAmount())
                    .compensatedAt(lockedSaving.getClosedAt() != null ? lockedSaving.getClosedAt() : Instant.now())
                    .build();
            idempotencyService.updateStatus(openRec, IdempotencyService.STATUS_COMPENSATED);
            idempotencyService.saveRecord(compKey, actorId, "INTERNAL_SAVING_OPEN_COMPENSATE",
                    cleanOpenKey, alreadyClosedRes, IdempotencyService.STATUS_COMPLETED);
            return alreadyClosedRes;
        }

        String depositLabel = (req.getDepositNumber() != null && !req.getDepositNumber().isBlank())
                ? req.getDepositNumber()
                : openRes.getSavingAccountNumber();
        String desc = "Hoàn trả tự động (Saga Compensation) giao dịch mở sổ " + depositLabel
                + " (Ref gốc: " + openRes.getReferenceCode() + ")";

        PostedResult compPosted = postingEngine.postDoubleEntry(
                TransactionType.ADJUSTMENT,
                savingAccId,
                sourceAccId,
                openTx.getAmount(),
                desc,
                compKey,
                "SAGA_COMPENSATION",
                openTx.getId(),
                List.of(
                        PostingLeg.builder()
                                .accountId(savingAccId)
                                .entryType(EntryType.DEBIT)
                                .amount(openTx.getAmount())
                                .description(desc)
                                .build(),
                        PostingLeg.builder()
                                .accountId(sourceAccId)
                                .entryType(EntryType.CREDIT)
                                .amount(openTx.getAmount())
                                .description(desc)
                                .build()
                ),
                true
        );

        lockedSaving.setStatus(AccountStatus.CLOSED);
        lockedSaving.setClosedAt(Instant.now());
        accountRepository.save(lockedSaving);

        openTx.setReversedByTransactionId(compPosted.transaction().getId());
        transactionRepository.save(openTx);

        InternalCompensateOpenSavingResponse compRes = InternalCompensateOpenSavingResponse.builder()
                .outcome("COMPENSATED")
                .savingAccountId(savingAccId)
                .compensationTransactionId(compPosted.transaction().getId())
                .compensationReferenceCode(compPosted.transaction().getReferenceCode())
                .refundedAmount(openTx.getAmount())
                .compensatedAt(Instant.now())
                .build();

        idempotencyService.updateStatus(openRec, IdempotencyService.STATUS_COMPENSATED);
        idempotencyService.saveRecord(compKey, actorId, "INTERNAL_SAVING_OPEN_COMPENSATE",
                cleanOpenKey, compRes, IdempotencyService.STATUS_COMPLETED);

        auditClient.logAction("SAVING_OPEN_COMPENSATED", "TRANSACTION",
                compPosted.transaction().getReferenceCode(),
                Map.of("originalReferenceCode", openRes.getReferenceCode()),
                compPosted.transaction(),
                desc + (req.getReason() != null ? " | Lý do: " + req.getReason() : ""));

        return compRes;
    }

    @Transactional
    public InternalSettleSavingLedgerResponse internalSettleSaving(String idempotencyKey,
                                                                   InternalSettleSavingLedgerRequest req) {
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                req.getUserId().toString(),
                "INTERNAL_SAVING_SETTLE",
                req,
                InternalSettleSavingLedgerResponse.class,
                () -> {
                    // Self-heal if savings account was already settled on ledger during a prior interrupted attempt
                    Optional<Transaction> priorSettleTx = transactionRepository
                            .findFirstBySourceAccountIdAndTypeAndStatusOrderByCreatedAtDesc(
                                    req.getSavingAccountId(), TransactionType.SAVING_SETTLEMENT, TransactionStatus.SUCCESS);
                    if (priorSettleTx.isPresent()) {
                        Transaction settledTx = priorSettleTx.get();
                        return InternalSettleSavingLedgerResponse.builder()
                                .transactionId(settledTx.getId())
                                .referenceCode(settledTx.getReferenceCode())
                                .totalPaidOut(settledTx.getAmount())
                                .settledAt(settledTx.getCreatedAt())
                                .build();
                    }

                    if (req.getStepUpJti() != null && !req.getStepUpJti().isBlank()) {
                        consumeStepUpJtiOnce(req.getStepUpJti(), req.getUserId(), "SAVING_SETTLE");
                    }

                    Long interestExpenseId = getSystemAccountId(LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER);
                    Map<Long, String> requiredMap = new LinkedHashMap<>();
                    requiredMap.put(req.getSavingAccountId(), "Không tìm thấy tài khoản tiết kiệm");
                    requiredMap.put(req.getDestinationPaymentAccountId(), "Không tìm thấy tài khoản thanh toán nhận tất toán");
                    requiredMap.put(interestExpenseId, "System account missing: " + LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER);

                    // Lock all 3 accounts in strictly ascending ID order from the very first entity read!
                    Map<Long, Account> locked = lockAccountsInAscendingOrder(requiredMap);
                    Account savingAcc = locked.get(req.getSavingAccountId());
                    Account paymentAcc = locked.get(req.getDestinationPaymentAccountId());
                    Account interestExpenseAcc = locked.get(interestExpenseId);

                    // Strict Ownership & AccountType validation (Blocks IDOR payout to other users or SYSTEM accounts!)
                    if (savingAcc.getAccountType() != AccountType.SAVINGS) {
                        throw BusinessException.badRequest("INVALID_SAVING_ACCOUNT",
                                "Tài khoản nguồn tất toán bắt buộc phải là Tài khoản Tiết kiệm (SAVINGS)");
                    }
                    if (!req.getUserId().equals(savingAcc.getUserId())) {
                        throw BusinessException.forbidden("Tài khoản tiết kiệm không thuộc sở hữu của chủ sổ");
                    }
                    if (paymentAcc.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_DESTINATION_ACCOUNT_TYPE",
                                "Tài khoản nhận gốc và lãi tất toán bắt buộc phải là Tài khoản Thanh toán (PAYMENT), không được là tài khoản "
                                        + paymentAcc.getAccountType());
                    }
                    if (!req.getUserId().equals(paymentAcc.getUserId())) {
                        throw BusinessException.forbidden(
                                "Không được phép chuyển tiền gốc và lãi tất toán sang tài khoản của người khác (Chặn IDOR)");
                    }
                    if (paymentAcc.getStatus() != AccountStatus.ACTIVE) {
                        throw BusinessException.badRequest("INACTIVE_DESTINATION_ACCOUNT",
                                "Tài khoản thanh toán nhận tất toán phải ở trạng thái ACTIVE (Hiện tại: " + paymentAcc.getStatus() + ")");
                    }

                    BigDecimal principal = req.getPrincipalAmount().setScale(4, RoundingMode.HALF_UP);
                    BigDecimal interest = req.getInterestAmount().setScale(4, RoundingMode.HALF_UP);
                    BigDecimal totalPayout = principal.add(interest).setScale(4, RoundingMode.HALF_UP);

                    String desc = "Tất toán tiết kiệm sổ " + req.getDepositNumber()
                            + " (Gốc: " + principal.stripTrailingZeros().toPlainString()
                            + ", Lãi: " + interest.stripTrailingZeros().toPlainString() + ")";

                    List<PostingLeg> legs = new ArrayList<>();
                    legs.add(PostingLeg.builder()
                            .accountId(savingAcc.getId())
                            .entryType(EntryType.DEBIT)
                            .amount(principal)
                            .description("Tất toán gốc sổ " + req.getDepositNumber())
                            .build());
                    if (interest.compareTo(BigDecimal.ZERO) > 0) {
                        legs.add(PostingLeg.builder()
                                .accountId(interestExpenseAcc.getId())
                                .entryType(EntryType.DEBIT)
                                .amount(interest)
                                .description("Chi phí trả lãi tiết kiệm sổ " + req.getDepositNumber())
                                .build());
                    }
                    legs.add(PostingLeg.builder()
                            .accountId(paymentAcc.getId())
                            .entryType(EntryType.CREDIT)
                            .amount(totalPayout)
                            .description(desc)
                            .build());

                    PostedResult posted = postingEngine.postDoubleEntry(
                            TransactionType.SAVING_SETTLEMENT,
                            savingAcc.getId(),
                            paymentAcc.getId(),
                            totalPayout,
                            desc,
                            idempotencyKey,
                            req.getUserId().toString(),
                            null,
                            legs
                    );

                    // Soft-close savings account after payout reduces balance to 0
                    Account lockedSaving = accountRepository.findByIdForUpdate(savingAcc.getId()).orElseThrow();
                    lockedSaving.setStatus(AccountStatus.CLOSED);
                    lockedSaving.setClosedAt(Instant.now());
                    accountRepository.save(lockedSaving);

                    return InternalSettleSavingLedgerResponse.builder()
                            .transactionId(posted.transaction().getId())
                            .referenceCode(posted.transaction().getReferenceCode())
                            .totalPaidOut(totalPayout)
                            .settledAt(Instant.now())
                            .build();
                }
        );
    }

    @Transactional
    public InternalCheckSettleStatusResponse internalCheckSettleStatus(String settleIdempotencyKey,
                                                                       InternalCheckSettleStatusRequest req) {
        String actorId = req.getUserId().toString();
        Optional<IdempotencyRecord> recOpt = idempotencyService.findRecordLocked(settleIdempotencyKey, actorId);
        if (recOpt.isPresent()) {
            IdempotencyRecord rec = recOpt.get();
            if (rec.getStatus() == null || IdempotencyService.STATUS_COMPLETED.equals(rec.getStatus())) {
                InternalSettleSavingLedgerResponse cached = idempotencyService.deserializeResponse(
                        rec.getResponseBody(), InternalSettleSavingLedgerResponse.class);
                return InternalCheckSettleStatusResponse.builder()
                        .settled(true)
                        .result(cached)
                        .build();
            }
        }

        if (req.getSavingAccountId() != null) {
            Optional<Transaction> priorSettleTx = transactionRepository
                    .findFirstBySourceAccountIdAndTypeAndStatusOrderByCreatedAtDesc(
                            req.getSavingAccountId(), TransactionType.SAVING_SETTLEMENT, TransactionStatus.SUCCESS);
            if (priorSettleTx.isPresent()) {
                Transaction tx = priorSettleTx.get();
                return InternalCheckSettleStatusResponse.builder()
                        .settled(true)
                        .result(InternalSettleSavingLedgerResponse.builder()
                                .transactionId(tx.getId())
                                .referenceCode(tx.getReferenceCode())
                                .totalPaidOut(tx.getAmount())
                                .settledAt(tx.getCreatedAt())
                                .build())
                        .build();
            }
        }

        return InternalCheckSettleStatusResponse.builder()
                .settled(false)
                .result(null)
                .build();
    }

    // =========================================================================
    // Transaction History & Privacy-Safe Detail (FR-14 & Issue 5)
    // =========================================================================

    public PageResponse<Transaction> searchTransactions(Long accountId,
                                                        TransactionType type,
                                                        TransactionStatus status,
                                                        String referenceCode,
                                                        LocalDate fromDate,
                                                        LocalDate toDate,
                                                        int page,
                                                        int size) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();

        List<Long> allowedAccountIds = null;
        if (!principal.isAdmin()) {
            List<Account> myAccounts = accountRepository.findByUserIdOrderByIdAsc(principal.getUserId());
            allowedAccountIds = myAccounts.stream().map(Account::getId).toList();
            if (allowedAccountIds.isEmpty()) {
                return PageResponse.<Transaction>builder()
                        .content(List.of()).page(page).size(size).totalElements(0).totalPages(0).build();
            }
            if (accountId != null && !allowedAccountIds.contains(accountId)) {
                throw BusinessException.forbidden("Bạn không có quyền xem lịch sử của tài khoản này");
            }
        }

        final List<Long> scopedIds = allowedAccountIds;
        Specification<Transaction> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (accountId != null) {
                predicates.add(cb.or(
                        cb.equal(root.get("sourceAccountId"), accountId),
                        cb.equal(root.get("destinationAccountId"), accountId)
                ));
            } else if (scopedIds != null) {
                predicates.add(cb.or(
                        root.get("sourceAccountId").in(scopedIds),
                        root.get("destinationAccountId").in(scopedIds)
                ));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (referenceCode != null && !referenceCode.isBlank()) {
                predicates.add(cb.like(cb.lower(root.get("referenceCode")),
                        "%" + referenceCode.trim().toLowerCase() + "%"));
            }
            if (fromDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"),
                        fromDate.atStartOfDay().toInstant(ZoneOffset.UTC)));
            }
            if (toDate != null) {
                predicates.add(cb.lessThan(root.get("createdAt"),
                        toDate.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Transaction> result = transactionRepository.findAll(
                spec,
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.by(Sort.Direction.DESC, "createdAt"))
        );

        return PageResponse.<Transaction>builder()
                .content(result.getContent())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    public TransactionDetailResponse getTransactionDetail(UUID id) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Transaction tx = transactionRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy giao dịch"));

        Set<Long> myAccIds = Set.of();
        if (!principal.isAdmin()) {
            myAccIds = accountRepository.findByUserIdOrderByIdAsc(principal.getUserId())
                    .stream().map(Account::getId).collect(Collectors.toSet());
            boolean ownsInvolved = (tx.getSourceAccountId() != null && myAccIds.contains(tx.getSourceAccountId()))
                    || (tx.getDestinationAccountId() != null && myAccIds.contains(tx.getDestinationAccountId()));
            if (!ownsInvolved) {
                throw BusinessException.forbidden("Bạn không có quyền xem chi tiết giao dịch này");
            }
        }

        List<LedgerEntry> entries = ledgerEntryRepository.findByTransactionIdOrderByIdAsc(id);
        // Issue 5: Counterparty balanceAfter is stripped from the DTO when !principal.isAdmin()
        return TransactionDetailResponse.of(tx, entries, principal.isAdmin(), myAccIds);
    }

    public Account getSystemAccount(String accountNumber) {
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new IllegalStateException("System account missing: " + accountNumber));
    }

    private Long getSystemAccountId(String accountNumber) {
        return resolveAccountIdByNumber(accountNumber)
                .orElseThrow(() -> new IllegalStateException("System account missing: " + accountNumber));
    }

    private Optional<Long> resolveAccountIdByNumber(String accountNumber) {
        Optional<Long> projected = accountRepository.findIdByAccountNumber(accountNumber);
        if (projected.isPresent()) {
            return projected;
        }
        return accountRepository.findByAccountNumber(accountNumber).map(Account::getId);
    }

    private Map<Long, Account> lockAccountsInAscendingOrder(Map<Long, String> notFoundMessagesById) {
        List<Long> sortedIds = notFoundMessagesById.keySet().stream().distinct().sorted().toList();
        Map<Long, Account> locked = new LinkedHashMap<>();
        for (Long id : sortedIds) {
            Account acc = accountRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> BusinessException.notFound(
                            notFoundMessagesById.getOrDefault(id, "Không tìm thấy tài khoản ID=" + id)));
            locked.put(id, acc);
        }
        return locked;
    }

    // --- Helpers ---

    private void consumeStepUpJtiOnce(String jti, UUID userId, String scope) {
        if (jti == null || jti.isBlank()) {
            throw new BusinessException("INVALID_OTP_TOKEN", 403, "Token OTP thiếu định danh phiên (jti)");
        }
        if (stepUpTokenRepository.existsByJti(jti)) {
            throw BusinessException.badRequest("OTP_TOKEN_ALREADY_USED",
                    "Mã xác thực OTP này đã được sử dụng cho một giao dịch trước đó. Vui lòng nhập mã OTP mới.");
        }
        try {
            stepUpTokenRepository.saveAndFlush(ConsumedStepUpToken.builder()
                    .jti(jti)
                    .userId(userId)
                    .scope(scope)
                    .build());
        } catch (DataIntegrityViolationException dive) {
            throw BusinessException.badRequest("OTP_TOKEN_ALREADY_USED",
                    "Mã xác thực OTP này đã được sử dụng. Vui lòng nhập mã OTP mới.");
        }
    }

    private CustomerSummaryDto resolveRequiredCustomerProfile(UUID userId, UUID jwtCustomerId) {
        CustomerSummaryDto cust = jwtCustomerId != null
                ? customerClient.findByCustomerId(jwtCustomerId)
                : customerClient.findByUserId(userId);
        if (cust == null) {
            cust = customerClient.findByUserId(userId);
        }
        if (cust == null) {
            throw BusinessException.badRequest("KYC_PROFILE_REQUIRED",
                    "Không tìm thấy Hồ sơ định danh Khách hàng (KYC). Vui lòng hoàn tất thông tin tại mục Hồ sơ KYC trước.");
        }
        return cust;
    }

    private CustomerSummaryDto resolveCustomerForAccount(Account acc) {
        if (acc.getAccountType() == AccountType.SYSTEM) return null;
        if (acc.getCustomerId() != null) {
            return customerClient.findByCustomerId(acc.getCustomerId());
        }
        if (acc.getUserId() != null) {
            return customerClient.findByUserId(acc.getUserId());
        }
        return null;
    }

    private List<AccountDto> enrichAccountsWithMasterCustomer(List<Account> raw) {
        Map<UUID, CustomerSummaryDto> byCustId = customerClient.batchByCustomerIds(
                raw.stream().map(Account::getCustomerId).toList()
        );
        List<UUID> missingUserIds = raw.stream()
                .filter(a -> a.getAccountType() != AccountType.SYSTEM && a.getCustomerId() == null && a.getUserId() != null)
                .map(Account::getUserId)
                .toList();
        Map<UUID, CustomerSummaryDto> byUserId = customerClient.batchByUserIds(missingUserIds);

        return raw.stream().map(acc -> {
            CustomerSummaryDto cust = acc.getCustomerId() != null
                    ? byCustId.get(acc.getCustomerId())
                    : (acc.getUserId() != null ? byUserId.get(acc.getUserId()) : null);
            return AccountDto.from(acc, cust);
        }).toList();
    }

    private String generateUniqueAccountNumber(String prefix) {
        for (int i = 0; i < 20; i++) {
            long num = ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
            String candidate = prefix + num;
            if (!accountRepository.existsByAccountNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate unique account number");
    }

    private String normalizeAccountName(String raw) {
        String nfd = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toUpperCase();
    }
}

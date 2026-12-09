package com.minibanking.ledger.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.LedgerEntryRepository;
import com.minibanking.ledger.repository.TransactionRepository;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import jakarta.persistence.criteria.Predicate;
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

@Service
public class AccountLedgerService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final LedgerPostingEngine postingEngine;
    private final IdempotencyService idempotencyService;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;

    public AccountLedgerService(AccountRepository accountRepository,
                                TransactionRepository transactionRepository,
                                LedgerEntryRepository ledgerEntryRepository,
                                LedgerPostingEngine postingEngine,
                                IdempotencyService idempotencyService,
                                JwtUtil jwtUtil,
                                AuditClient auditClient) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.postingEngine = postingEngine;
        this.idempotencyService = idempotencyService;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
    }

    @Transactional
    public Account openPaymentAccount(OpenPaymentAccountRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        UUID ownerId = principal.isAdmin() && req.getUserId() != null ? req.getUserId() : principal.getUserId();

        String normalizedName = normalizeAccountName(req.getAccountName());
        Account account = Account.builder()
                .accountNumber(generateUniqueAccountNumber("1902"))
                .userId(ownerId)
                .accountName(normalizedName)
                .accountType(AccountType.PAYMENT)
                .normalBalance(NormalBalance.CREDIT)
                .status(AccountStatus.ACTIVE)
                .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                .currency("VND")
                .build();
        account = accountRepository.save(account);

        auditClient.logAction("ACCOUNT_OPENED", "ACCOUNT", account.getAccountNumber(),
                null, account, "Mở tài khoản thanh toán " + account.getAccountNumber());
        return account;
    }

    public List<Account> listAccounts(boolean includeSystem) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (principal.isAdmin()) {
            return includeSystem
                    ? accountRepository.findAllByOrderByIdAsc()
                    : accountRepository.findByAccountTypeNotOrderByIdDesc(AccountType.SYSTEM);
        }
        return accountRepository.findByUserIdOrderByIdAsc(principal.getUserId());
    }

    public Account getAccountById(Long id) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Account account = accountRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản"));
        if (!principal.isAdmin() && !principal.getUserId().equals(account.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền truy cập tài khoản này (NFR 2.5)");
        }
        return account;
    }

    public AccountLookupResponse lookupByAccountNumber(String accountNumber) {
        SecurityContext.requireAuthenticated();
        Account acc = accountRepository.findByAccountNumber(accountNumber.trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy số tài khoản " + accountNumber));
        if (acc.getAccountType() == AccountType.SYSTEM) {
            throw BusinessException.notFound("Không tìm thấy tài khoản khách hàng");
        }
        return AccountLookupResponse.builder()
                .id(acc.getId())
                .accountNumber(acc.getAccountNumber())
                .accountName(acc.getAccountName())
                .accountType(acc.getAccountType())
                .status(acc.getStatus())
                .build();
    }

    @Transactional
    public Account updateAccountStatus(Long accountId, UpdateAccountStatusRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Account acc = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản"));

        if (acc.getAccountType() == AccountType.SYSTEM) {
            throw BusinessException.badRequest("CANNOT_MODIFY_SYSTEM_ACCOUNT", "Không thể khóa/đóng tài khoản hệ thống");
        }
        if (!principal.isAdmin()) {
            if (!principal.getUserId().equals(acc.getUserId())) {
                throw BusinessException.forbidden("Không có quyền thao tác trên tài khoản của người khác");
            }
            if (acc.getStatus() == AccountStatus.FROZEN && req.getStatus() == AccountStatus.ACTIVE) {
                throw BusinessException.forbidden("Chỉ Quản trị viên (ADMIN) mới có quyền mở khóa (Unfreeze) tài khoản");
            }
        }
        if (acc.getStatus() == AccountStatus.CLOSED) {
            throw BusinessException.badRequest("ACCOUNT_ALREADY_CLOSED", "Tài khoản đã đóng vĩnh viễn, không thể thay đổi trạng thái");
        }
        if (req.getStatus() == AccountStatus.CLOSED && acc.getBalance().compareTo(BigDecimal.ZERO) > 0) {
            throw BusinessException.badRequest("NON_ZERO_BALANCE", "Chỉ có thể đóng tài khoản khi số dư bằng 0");
        }

        Map<String, Object> oldSnap = Map.of("accountNumber", acc.getAccountNumber(), "status", acc.getStatus());
        acc.setStatus(req.getStatus());
        accountRepository.save(acc);

        Map<String, Object> newSnap = Map.of("accountNumber", acc.getAccountNumber(), "status", acc.getStatus());
        auditClient.logAction("ACCOUNT_STATUS_CHANGED", "ACCOUNT", acc.getAccountNumber(),
                oldSnap, newSnap, "Chuyển trạng thái tài khoản " + acc.getAccountNumber() + " sang " + req.getStatus());
        return acc;
    }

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
                    Account target = accountRepository.findById(accountId)
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản nhận"));
                    if (target.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_ACCOUNT_TYPE",
                                "Chỉ được khởi tạo số dư vào tài khoản thanh toán (PAYMENT)");
                    }
                    Account cashVault = getSystemAccount(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER);
                    String desc = (req.getDescription() != null && !req.getDescription().isBlank())
                            ? req.getDescription().trim()
                            : "Khởi tạo số dư tài khoản " + target.getAccountNumber();

                    TransactionDetailResponse res = postingEngine.postDoubleEntry(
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
                            ),
                            false
                    );

                    auditClient.logAction("INITIAL_BALANCE_FUNDED", "TRANSACTION",
                            res.getTransaction().getReferenceCode(),
                            null, res.getTransaction(),
                            "Khởi tạo số dư " + req.getAmount() + " VND cho TK " + target.getAccountNumber());
                    return res;
                }
        );
    }

    @Transactional
    public TransactionDetailResponse internalTransfer(String idempotencyKey,
                                                      String stepUpToken,
                                                      InternalTransferRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();

        // FR-04: Enforce 2FA Step-Up OTP verification for sensitive transfers
        jwtUtil.verifyStepUpToken(stepUpToken, principal.getUserId(), "TRANSFER");

        return idempotencyService.executeIdempotent(
                idempotencyKey,
                principal.getUserId().toString(),
                "INTERNAL_TRANSFER",
                req,
                TransactionDetailResponse.class,
                () -> {
                    Account source = accountRepository.findById(req.getSourceAccountId())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản nguồn"));

                    // NFR 2.5: Strict account ownership check
                    if (!principal.getUserId().equals(source.getUserId())) {
                        throw BusinessException.forbidden("Bạn không sở hữu tài khoản nguồn này (NFR 2.5)");
                    }
                    if (source.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_SOURCE_ACCOUNT",
                                "Chỉ được chuyển tiền từ Tài khoản Thanh toán (PAYMENT)");
                    }

                    Account dest = accountRepository.findByAccountNumber(req.getDestinationAccountNumber().trim())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản người nhận " + req.getDestinationAccountNumber()));

                    if (dest.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_DESTINATION_ACCOUNT",
                                "Tài khoản nhận phải là Tài khoản Thanh toán (PAYMENT)");
                    }
                    if (source.getId().equals(dest.getId())) {
                        throw BusinessException.badRequest("SAME_ACCOUNT_TRANSFER",
                                "Tài khoản nguồn và tài khoản nhận không được trùng nhau");
                    }

                    String desc = (req.getDescription() != null && !req.getDescription().isBlank())
                            ? req.getDescription().trim()
                            : source.getAccountName() + " chuyen tien";

                    TransactionDetailResponse res = postingEngine.postDoubleEntry(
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
                            ),
                            false
                    );

                    auditClient.logAction("INTERNAL_TRANSFER", "TRANSACTION",
                            res.getTransaction().getReferenceCode(),
                            null, res.getTransaction(),
                            "Chuyển tiền nội bộ " + req.getAmount() + " VND từ " + source.getAccountNumber() + " sang " + dest.getAccountNumber());
                    return res;
                }
        );
    }

    @Transactional
    public TransactionDetailResponse reverseTransaction(UUID transactionId,
                                                        String idempotencyKey,
                                                        ReverseTransactionRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                admin.getUserId().toString(),
                "REVERSE_TX:" + transactionId,
                req,
                TransactionDetailResponse.class,
                () -> {
                    Transaction original = transactionRepository.findById(transactionId)
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy giao dịch gốc"));

                    if (original.getStatus() == TransactionStatus.REVERSED) {
                        throw BusinessException.conflict("ALREADY_REVERSED", "Giao dịch này đã được đảo trước đó");
                    }
                    if (original.getStatus() != TransactionStatus.SUCCESS) {
                        throw BusinessException.badRequest("CANNOT_REVERSE", "Chỉ có thể đảo giao dịch ở trạng thái SUCCESS");
                    }
                    if (original.getType() == TransactionType.REVERSAL) {
                        throw BusinessException.badRequest("CANNOT_REVERSE_REVERSAL", "Không thể đảo một bút toán đảo");
                    }

                    List<LedgerEntry> originalEntries = ledgerEntryRepository.findByTransactionIdOrderByIdAsc(original.getId());
                    List<PostingLeg> reversalLegs = originalEntries.stream()
                            .map(e -> PostingLeg.builder()
                                    .accountId(e.getAccountId())
                                    .entryType(e.getEntryType() == EntryType.DEBIT ? EntryType.CREDIT : EntryType.DEBIT)
                                    .amount(e.getAmount())
                                    .description("Đảo giao dịch " + original.getReferenceCode() + ": " + req.getReason())
                                    .build())
                            .toList();

                    TransactionDetailResponse reversalRes = postingEngine.postDoubleEntry(
                            TransactionType.REVERSAL,
                            original.getDestinationAccountId(),
                            original.getSourceAccountId(),
                            original.getAmount(),
                            "Đảo giao dịch " + original.getReferenceCode() + " - Lý do: " + req.getReason(),
                            idempotencyKey,
                            admin.getUsername(),
                            original.getId(),
                            reversalLegs,
                            true
                    );

                    Map<String, Object> oldSnap = Map.of("referenceCode", original.getReferenceCode(), "status", original.getStatus());
                    original.setStatus(TransactionStatus.REVERSED);
                    original.setReversedByTransactionId(reversalRes.getTransaction().getId());
                    transactionRepository.save(original);

                    Map<String, Object> newSnap = Map.of(
                            "referenceCode", original.getReferenceCode(),
                            "status", original.getStatus(),
                            "reversedBy", reversalRes.getTransaction().getReferenceCode()
                    );
                    auditClient.logAction("TRANSACTION_REVERSED", "TRANSACTION",
                            original.getReferenceCode(), oldSnap, newSnap,
                            "Hoàn tác giao dịch " + original.getReferenceCode() + ": " + req.getReason());

                    return reversalRes;
                }
        );
    }

    // --- Internal Atomic Hooks for saving-service (FR-06, FR-11, NFR 2.1) ---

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
                    Account sourcePayment = accountRepository.findById(req.getSourcePaymentAccountId())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản thanh toán nguồn"));
                    if (!req.getUserId().equals(sourcePayment.getUserId())) {
                        throw BusinessException.forbidden("Tài khoản thanh toán không thuộc sở hữu của khách hàng");
                    }
                    if (sourcePayment.getAccountType() != AccountType.PAYMENT) {
                        throw BusinessException.badRequest("INVALID_SOURCE_ACCOUNT",
                                "Chỉ được trích tiền gửi tiết kiệm từ Tài khoản Thanh toán");
                    }

                    Account savingAcc = Account.builder()
                            .accountNumber(generateUniqueAccountNumber("2902"))
                            .userId(req.getUserId())
                            .accountName(sourcePayment.getAccountName())
                            .accountType(AccountType.SAVINGS)
                            .normalBalance(NormalBalance.CREDIT)
                            .status(AccountStatus.ACTIVE)
                            .balance(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP))
                            .currency("VND")
                            .interestRate(req.getAnnualInterestRate())
                            .termMonths(req.getTermMonths())
                            .build();
                    savingAcc = accountRepository.save(savingAcc);

                    String desc = "Gửi tiết kiệm sổ " + req.getDepositNumber() + " (" + req.getTermMonths() + " tháng)";
                    TransactionDetailResponse txRes = postingEngine.postDoubleEntry(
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
                            ),
                            false
                    );

                    return InternalOpenSavingLedgerResponse.builder()
                            .savingAccountId(savingAcc.getId())
                            .savingAccountNumber(savingAcc.getAccountNumber())
                            .sourcePaymentAccountNumber(sourcePayment.getAccountNumber())
                            .transactionId(txRes.getTransaction().getId())
                            .referenceCode(txRes.getTransaction().getReferenceCode())
                            .build();
                }
        );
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
                    Account savingAcc = accountRepository.findById(req.getSavingAccountId())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản tiết kiệm"));
                    Account paymentAcc = accountRepository.findById(req.getDestinationPaymentAccountId())
                            .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản thanh toán nhận tất toán"));
                    Account interestExpenseAcc = getSystemAccount(LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER);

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

                    TransactionDetailResponse txRes = postingEngine.postDoubleEntry(
                            TransactionType.SAVING_SETTLEMENT,
                            savingAcc.getId(),
                            paymentAcc.getId(),
                            totalPayout,
                            desc,
                            idempotencyKey,
                            req.getUserId().toString(),
                            null,
                            legs,
                            false
                    );

                    // Close the savings account now that principal has been fully paid out
                    Account lockedSaving = accountRepository.findByIdForUpdate(savingAcc.getId()).orElseThrow();
                    lockedSaving.setStatus(AccountStatus.CLOSED);
                    accountRepository.save(lockedSaving);

                    return InternalSettleSavingLedgerResponse.builder()
                            .transactionId(txRes.getTransaction().getId())
                            .referenceCode(txRes.getTransaction().getReferenceCode())
                            .totalPaidOut(totalPayout)
                            .settledAt(Instant.now())
                            .build();
                }
        );
    }

    // --- Transaction History & Filtering (FR-14) ---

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
                PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))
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

        if (!principal.isAdmin()) {
            List<Long> myAccIds = accountRepository.findByUserIdOrderByIdAsc(principal.getUserId())
                    .stream().map(Account::getId).toList();
            boolean ownsInvolved = (tx.getSourceAccountId() != null && myAccIds.contains(tx.getSourceAccountId()))
                    || (tx.getDestinationAccountId() != null && myAccIds.contains(tx.getDestinationAccountId()));
            if (!ownsInvolved) {
                throw BusinessException.forbidden("Bạn không có quyền xem chi tiết giao dịch này");
            }
        }

        List<LedgerEntry> entries = ledgerEntryRepository.findByTransactionIdOrderByIdAsc(id);
        return TransactionDetailResponse.builder()
                .transaction(tx)
                .entries(entries)
                .build();
    }

    public Account getSystemAccount(String accountNumber) {
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new IllegalStateException("System account missing: " + accountNumber));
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

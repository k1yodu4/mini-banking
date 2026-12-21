package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.controller.InternalSavingsLedgerController;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.*;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AccountLedgerBusinessAndSecurityTest {

    private static final UUID ADMIN_MAKER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ADMIN_CHECKER_ID = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final UUID CUST1_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CUST2_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID CUST1_PROFILE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID CUST2_PROFILE_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");

    private ObjectMapper objectMapper;
    private JwtUtil jwtUtil;
    private AccountRepository accountRepo;
    private AccountOpeningRequestRepository openingReqRepo;
    private AdjustmentRequestRepository adjRepo;
    private ConsumedStepUpTokenRepository stepUpRepo;
    private TransactionRepository txRepo;
    private LedgerEntryRepository entryRepo;
    private IdempotencyRecordRepository idempRepo;

    private LedgerPostingEngine postingEngine;
    private AccountLedgerService ledgerService;
    private ReconciliationService reconciliationService;
    private InternalSavingsLedgerController internalController;

    private final Map<Long, Account> accounts = new ConcurrentHashMap<>();
    private final Map<Long, AccountOpeningRequest> openingRequests = new ConcurrentHashMap<>();
    private final Map<Long, AdjustmentRequest> adjustments = new ConcurrentHashMap<>();
    private final Set<String> consumedJtis = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Transaction> transactions = new ConcurrentHashMap<>();
    private final List<LedgerEntry> entries = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, IdempotencyRecord> idempRecords = new ConcurrentHashMap<>();

    private final AtomicLong accSeq = new AtomicLong(100);
    private final AtomicLong reqSeq = new AtomicLong(1);
    private final AtomicLong adjSeq = new AtomicLong(1);
    private final AtomicLong entrySeq = new AtomicLong(1);
    private final AtomicLong idempSeq = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().findAndAddModules().build();
        jwtUtil = new JwtUtil("UnitTestingJwtSecretKeyForMiniBanking2026Secure!");

        accounts.clear();
        openingRequests.clear();
        adjustments.clear();
        consumedJtis.clear();
        transactions.clear();
        entries.clear();
        idempRecords.clear();

        // Seed SYSTEM accounts (IDs 1 and 2) + Customer 1 & Customer 2 PAYMENT accounts (IDs 10 and 11)
        seedAccount(1L, LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER, null, null,
                "SYSTEM_CASH_VAULT", AccountType.SYSTEM, NormalBalance.DEBIT, AccountStatus.ACTIVE, "0.0000");
        seedAccount(2L, LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER, null, null,
                "SYSTEM_INTEREST_EXPENSE", AccountType.SYSTEM, NormalBalance.DEBIT, AccountStatus.ACTIVE, "0.0000");
        seedAccount(10L, "190200000001", CUST1_USER_ID, CUST1_PROFILE_ID,
                "NGUYEN VAN AN", AccountType.PAYMENT, NormalBalance.CREDIT, AccountStatus.ACTIVE, "0.0000");
        seedAccount(11L, "190200000002", CUST2_USER_ID, CUST2_PROFILE_ID,
                "TRAN THI BINH", AccountType.PAYMENT, NormalBalance.CREDIT, AccountStatus.ACTIVE, "0.0000");

        accountRepo = mock(AccountRepository.class);
        when(accountRepo.findById(anyLong())).thenAnswer(i -> Optional.ofNullable(accounts.get(i.<Long>getArgument(0))));
        when(accountRepo.findByIdForUpdate(anyLong())).thenAnswer(i -> Optional.ofNullable(accounts.get(i.<Long>getArgument(0))));
        when(accountRepo.findByAccountNumber(anyString())).thenAnswer(i ->
                accounts.values().stream().filter(a -> a.getAccountNumber().equals(i.getArgument(0))).findFirst());
        when(accountRepo.findByUserIdOrderByIdAsc(any(UUID.class))).thenAnswer(i ->
                accounts.values().stream()
                        .filter(a -> i.getArgument(0).equals(a.getUserId()))
                        .sorted(Comparator.comparing(Account::getId))
                        .toList());
        when(accountRepo.findAllByOrderByIdAsc()).thenAnswer(i ->
                accounts.values().stream().sorted(Comparator.comparing(Account::getId)).toList());
        when(accountRepo.existsByAccountNumber(anyString())).thenAnswer(i ->
                accounts.values().stream().anyMatch(a -> a.getAccountNumber().equals(i.getArgument(0))));
        when(accountRepo.existsByCustomerIdAndAccountTypeAndStatusIn(any(), any(), anyCollection())).thenAnswer(i -> {
            UUID cid = i.getArgument(0);
            AccountType type = i.getArgument(1);
            Collection<AccountStatus> sts = i.getArgument(2);
            return accounts.values().stream()
                    .anyMatch(a -> Objects.equals(cid, a.getCustomerId()) && a.getAccountType() == type && sts.contains(a.getStatus()));
        });
        when(accountRepo.save(any(Account.class))).thenAnswer(i -> saveAccount(i.getArgument(0)));
        when(accountRepo.saveAndFlush(any(Account.class))).thenAnswer(i -> saveAccount(i.getArgument(0)));
        when(accountRepo.saveAll(any())).thenAnswer(i -> {
            List<Account> saved = new ArrayList<>();
            for (Account a : i.<Iterable<Account>>getArgument(0)) {
                saved.add(saveAccount(a));
            }
            return saved;
        });

        openingReqRepo = mock(AccountOpeningRequestRepository.class);
        when(openingReqRepo.existsByCustomerIdAndRequestedAccountTypeAndStatus(any(), any(), anyString())).thenAnswer(i -> {
            UUID cid = i.getArgument(0);
            AccountType t = i.getArgument(1);
            String st = i.getArgument(2);
            return openingRequests.values().stream()
                    .anyMatch(r -> Objects.equals(cid, r.getCustomerId()) && r.getRequestedAccountType() == t && st.equals(r.getStatus()));
        });
        when(openingReqRepo.findByIdForUpdate(anyLong())).thenAnswer(i ->
                Optional.ofNullable(openingRequests.get(i.<Long>getArgument(0))));
        when(openingReqRepo.saveAndFlush(any(AccountOpeningRequest.class))).thenAnswer(i -> {
            AccountOpeningRequest r = i.getArgument(0);
            if (r.getId() == null) {
                r.setId(reqSeq.getAndIncrement());
            }
            openingRequests.put(r.getId(), r);
            return r;
        });

        adjRepo = mock(AdjustmentRequestRepository.class);
        when(adjRepo.findByIdForUpdate(anyLong())).thenAnswer(i ->
                Optional.ofNullable(adjustments.get(i.<Long>getArgument(0))));
        when(adjRepo.save(any(AdjustmentRequest.class))).thenAnswer(i -> {
            AdjustmentRequest a = i.getArgument(0);
            if (a.getId() == null) {
                a.setId(adjSeq.getAndIncrement());
            }
            adjustments.put(a.getId(), a);
            return a;
        });

        stepUpRepo = mock(ConsumedStepUpTokenRepository.class);
        when(stepUpRepo.existsByJti(anyString())).thenAnswer(i -> consumedJtis.contains(i.<String>getArgument(0)));
        when(stepUpRepo.saveAndFlush(any(ConsumedStepUpToken.class))).thenAnswer(i -> {
            ConsumedStepUpToken t = i.getArgument(0);
            consumedJtis.add(t.getJti());
            return t;
        });

        txRepo = mock(TransactionRepository.class);
        when(txRepo.save(any(Transaction.class))).thenAnswer(i -> {
            Transaction t = i.getArgument(0);
            if (t.getId() == null) {
                t.setId(UUID.randomUUID());
            }
            t.prePersist();
            transactions.put(t.getId(), t);
            return t;
        });
        when(txRepo.findById(any(UUID.class))).thenAnswer(i -> Optional.ofNullable(transactions.get(i.<UUID>getArgument(0))));
        when(txRepo.existsByAccountAndStatus(anyLong(), any())).thenAnswer(i -> {
            Long accId = i.getArgument(0);
            TransactionStatus st = i.getArgument(1);
            return transactions.values().stream()
                    .anyMatch(t -> t.getStatus() == st && (Objects.equals(accId, t.getSourceAccountId()) || Objects.equals(accId, t.getDestinationAccountId())));
        });

        entryRepo = mock(LedgerEntryRepository.class);
        when(entryRepo.save(any(LedgerEntry.class))).thenAnswer(i -> {
            LedgerEntry e = i.getArgument(0);
            if (e.getId() == null) {
                e.setId(entrySeq.getAndIncrement());
            }
            entries.add(e);
            return e;
        });
        when(entryRepo.findByTransactionIdOrderByIdAsc(any(UUID.class))).thenAnswer(i ->
                entries.stream()
                        .filter(e -> i.getArgument(0).equals(e.getTransactionId()))
                        .sorted(Comparator.comparing(LedgerEntry::getId))
                        .toList());
        when(entryRepo.sumByEntryType(any(EntryType.class))).thenAnswer(i -> {
            EntryType type = i.getArgument(0);
            return entries.stream()
                    .filter(e -> e.getEntryType() == type)
                    .map(LedgerEntry::getAmount)
                    .reduce(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), BigDecimal::add);
        });
        when(entryRepo.sumGroupedByAccountAndEntryType()).thenAnswer(i -> {
            Map<String, BigDecimal> grouped = new LinkedHashMap<>();
            for (LedgerEntry e : entries) {
                String k = e.getAccountId() + "|" + e.getEntryType().name();
                grouped.merge(k, e.getAmount(), BigDecimal::add);
            }
            List<Object[]> rows = new ArrayList<>();
            for (Map.Entry<String, BigDecimal> ge : grouped.entrySet()) {
                String[] parts = ge.getKey().split("\\|");
                rows.add(new Object[]{Long.parseLong(parts[0]), EntryType.valueOf(parts[1]), ge.getValue()});
            }
            return rows;
        });

        idempRepo = mock(IdempotencyRecordRepository.class);
        when(idempRepo.findByIdempotencyKeyAndActorId(anyString(), anyString())).thenAnswer(i ->
                Optional.ofNullable(idempRecords.get(i.getArgument(0) + "|" + i.getArgument(1))));
        when(idempRepo.saveAndFlush(any(IdempotencyRecord.class))).thenAnswer(i -> {
            IdempotencyRecord r = i.getArgument(0);
            if (r.getId() == null) {
                r.setId(idempSeq.getAndIncrement());
            }
            r.prePersist();
            idempRecords.put(r.getIdempotencyKey() + "|" + r.getActorId(), r);
            return r;
        });

        AuditClient noOpAudit = new AuditClient("http://localhost:8085", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {}
        };
        CustomerDirectoryClient stubCustClient = new CustomerDirectoryClient(objectMapper, "http://localhost:8082", "sec") {
            @Override
            public CustomerSummaryDto findByCustomerId(UUID customerId) {
                if (CUST1_PROFILE_ID.equals(customerId)) {
                    return CustomerSummaryDto.builder().id(CUST1_PROFILE_ID).userId(CUST1_USER_ID).fullName("Nguyễn Văn An").build();
                }
                if (CUST2_PROFILE_ID.equals(customerId)) {
                    return CustomerSummaryDto.builder().id(CUST2_PROFILE_ID).userId(CUST2_USER_ID).fullName("Trần Thị Bình").build();
                }
                if (customerId != null) {
                    return CustomerSummaryDto.builder().id(customerId).fullName("Khách Hàng Mới").build();
                }
                return null;
            }

            @Override
            public CustomerSummaryDto findByUserId(UUID userId) {
                if (CUST1_USER_ID.equals(userId)) return findByCustomerId(CUST1_PROFILE_ID);
                if (CUST2_USER_ID.equals(userId)) return findByCustomerId(CUST2_PROFILE_ID);
                return null;
            }

            @Override
            public Map<UUID, CustomerSummaryDto> batchByCustomerIds(Collection<UUID> customerIds) {
                return Map.of();
            }
        };

        IdempotencyService idempotencyService = new IdempotencyService(idempRepo, objectMapper);
        postingEngine = new LedgerPostingEngine(accountRepo, txRepo, entryRepo);
        ledgerService = new AccountLedgerService(
                accountRepo, openingReqRepo, adjRepo, stepUpRepo,
                txRepo, entryRepo, postingEngine, idempotencyService,
                stubCustClient, jwtUtil, noOpAudit
        );
        reconciliationService = new ReconciliationService(accountRepo, entryRepo, stubCustClient);
        internalController = new InternalSavingsLedgerController(ledgerService, "InternalSecret123");

        // Fund Customer 1 with 5,000,000 VND via official double-entry initial deposit so ledger starts balanced
        asAdminMaker();
        InitialDepositRequest initReq = new InitialDepositRequest();
        initReq.setAmount(new BigDecimal("5000000"));
        initReq.setDescription("Seed balance customer1");
        ledgerService.fundInitialBalance(10L, "seed-init-cust1", initReq);
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    private Account saveAccount(Account a) {
        if (a.getId() == null) {
            a.setId(accSeq.getAndIncrement());
            a.prePersist();
        } else {
            a.preUpdate();
        }
        accounts.put(a.getId(), a);
        return a;
    }

    private void seedAccount(Long id, String number, UUID userId, UUID custId, String name,
                             AccountType type, NormalBalance nb, AccountStatus status, String balance) {
        Account acc = Account.builder()
                .id(id)
                .accountNumber(number)
                .userId(userId)
                .customerId(custId)
                .accountName(name)
                .accountType(type)
                .normalBalance(nb)
                .status(status)
                .balance(new BigDecimal(balance))
                .currency("VND")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        accounts.put(id, acc);
    }

    private void asAdminMaker() {
        SecurityContext.set(UserPrincipal.builder()
                .userId(ADMIN_MAKER_ID).username("admin").role(Role.ADMIN).build(), "127.0.0.1");
    }

    private void asAdminChecker() {
        SecurityContext.set(UserPrincipal.builder()
                .userId(ADMIN_CHECKER_ID).username("approver").role(Role.ADMIN).build(), "127.0.0.1");
    }

    private void asCustomer1() {
        SecurityContext.set(UserPrincipal.builder()
                .userId(CUST1_USER_ID).customerId(CUST1_PROFILE_ID).username("customer1").role(Role.CUSTOMER).build(), "127.0.0.1");
    }

    private void asCustomer2() {
        SecurityContext.set(UserPrincipal.builder()
                .userId(CUST2_USER_ID).customerId(CUST2_PROFILE_ID).username("customer2").role(Role.CUSTOMER).build(), "127.0.0.1");
    }

    private String stepUp(UUID userId, String username, String scope) {
        return jwtUtil.generateStepUpToken(userId, username, Role.CUSTOMER, scope, 180);
    }

    @Test
    void postingEngine_rejectsSingleLegAndUnbalancedEntries() {
        BusinessException singleLeg = assertThrows(BusinessException.class, () ->
                postingEngine.postDoubleEntry(
                        TransactionType.INTERNAL_TRANSFER, 10L, 11L, new BigDecimal("10000"),
                        "Single leg", "k1", "customer1", null,
                        List.of(PostingLeg.builder().accountId(10L).entryType(EntryType.DEBIT).amount(new BigDecimal("10000")).build())
                ));
        assertEquals("INVALID_DOUBLE_ENTRY", singleLeg.getErrorCode());

        BusinessException unbalanced = assertThrows(BusinessException.class, () ->
                postingEngine.postDoubleEntry(
                        TransactionType.INTERNAL_TRANSFER, 10L, 11L, new BigDecimal("10000"),
                        "Unbalanced", "k2", "customer1", null,
                        List.of(
                                PostingLeg.builder().accountId(10L).entryType(EntryType.DEBIT).amount(new BigDecimal("10000")).build(),
                                PostingLeg.builder().accountId(11L).entryType(EntryType.CREDIT).amount(new BigDecimal("9000")).build()
                        )
                ));
        assertEquals("UNBALANCED_LEDGER_ENTRIES", unbalanced.getErrorCode());
    }

    @Test
    void internalTransfer_updatesBalancesAndMasksRecipientBalanceAfterForPrivacy() {
        asCustomer1();
        InternalTransferRequest req = new InternalTransferRequest();
        req.setSourceAccountId(10L);
        req.setDestinationAccountNumber("190200000002");
        req.setAmount(new BigDecimal("1250000"));
        req.setDescription("Chuyen tien mua hang");

        TransactionDetailResponse res = ledgerService.internalTransfer(
                "tx-transfer-01", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), req);

        assertEquals(0, new BigDecimal("3750000").compareTo(accounts.get(10L).getBalance()));
        assertEquals(0, new BigDecimal("1250000").compareTo(accounts.get(11L).getBalance()));
        assertEquals(2, res.getEntries().size());

        LedgerEntryResponse senderLeg = res.getEntries().stream()
                .filter(e -> e.getAccountId().equals(10L)).findFirst().orElseThrow();
        LedgerEntryResponse recipientLeg = res.getEntries().stream()
                .filter(e -> e.getAccountId().equals(11L)).findFirst().orElseThrow();

        assertNotNull(senderLeg.getBalanceAfter(), "Sender must see own balanceAfter");
        assertNull(recipientLeg.getBalanceAfter(), "Recipient balanceAfter must be masked (null) for privacy");
    }

    @Test
    void internalTransfer_rejectsInsufficientBalanceSameAccountFrozenClosedAndSystemDestination() {
        asCustomer1();

        // 1. Insufficient balance
        InternalTransferRequest tooMuch = new InternalTransferRequest();
        tooMuch.setSourceAccountId(10L);
        tooMuch.setDestinationAccountNumber("190200000002");
        tooMuch.setAmount(new BigDecimal("9999999"));
        BusinessException exInsuff = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-insuff", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), tooMuch));
        assertEquals("INSUFFICIENT_BALANCE", exInsuff.getErrorCode());

        // 2. Self transfer
        InternalTransferRequest sameAcc = new InternalTransferRequest();
        sameAcc.setSourceAccountId(10L);
        sameAcc.setDestinationAccountNumber("190200000001");
        sameAcc.setAmount(new BigDecimal("50000"));
        BusinessException exSame = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-same", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), sameAcc));
        assertEquals("SAME_ACCOUNT_TRANSFER", exSame.getErrorCode());

        // 3. Transfer to SYSTEM account blocked
        InternalTransferRequest sysDest = new InternalTransferRequest();
        sysDest.setSourceAccountId(10L);
        sysDest.setDestinationAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER);
        sysDest.setAmount(new BigDecimal("50000"));
        BusinessException exSys = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-sys", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), sysDest));
        assertEquals("INVALID_DESTINATION_ACCOUNT", exSys.getErrorCode());

        // 4. Frozen destination blocked
        accounts.get(11L).setStatus(AccountStatus.FROZEN);
        InternalTransferRequest toFrozen = new InternalTransferRequest();
        toFrozen.setSourceAccountId(10L);
        toFrozen.setDestinationAccountNumber("190200000002");
        toFrozen.setAmount(new BigDecimal("50000"));
        BusinessException exFrozen = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-frozen", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), toFrozen));
        assertEquals("ACCOUNT_FROZEN", exFrozen.getErrorCode());

        // 5. Closed destination blocked
        accounts.get(11L).setStatus(AccountStatus.CLOSED);
        BusinessException exClosed = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-closed", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), toFrozen));
        assertEquals("ACCOUNT_CLOSED", exClosed.getErrorCode());
    }

    @Test
    void idorProtection_blocksCustomerFromReadingOrDebitingAnotherCustomersAccount() {
        asCustomer1();

        // Cannot read Customer 2's account
        BusinessException readEx = assertThrows(BusinessException.class, () -> ledgerService.getAccountDtoById(11L));
        assertEquals(403, readEx.getHttpStatus());

        // Cannot transfer from Customer 2's sourceAccountId
        InternalTransferRequest stealReq = new InternalTransferRequest();
        stealReq.setSourceAccountId(11L);
        stealReq.setDestinationAccountNumber("190200000001");
        stealReq.setAmount(new BigDecimal("100000"));
        BusinessException transferEx = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("k-idor-steal", stepUp(CUST1_USER_ID, "customer1", "TRANSFER"), stealReq));
        assertEquals(403, transferEx.getHttpStatus());

        // Cannot view transaction detail where Customer 1 is neither source nor destination
        Transaction foreignTx = Transaction.builder()
                .id(UUID.randomUUID())
                .referenceCode("TXN-FOREIGN-001")
                .type(TransactionType.INITIAL_DEPOSIT)
                .status(TransactionStatus.SUCCESS)
                .sourceAccountId(1L)
                .destinationAccountId(11L)
                .amount(new BigDecimal("500000"))
                .build();
        transactions.put(foreignTx.getId(), foreignTx);

        BusinessException txDetailEx = assertThrows(BusinessException.class, () ->
                ledgerService.getTransactionDetail(foreignTx.getId()));
        assertEquals(403, txDetailEx.getHttpStatus());
    }

    @Test
    void stepUpOtp_enforcesPresenceScopeUserBindingAndSingleUseAntiReplay() {
        asCustomer1();
        InternalTransferRequest req = new InternalTransferRequest();
        req.setSourceAccountId(10L);
        req.setDestinationAccountNumber("190200000002");
        req.setAmount(new BigDecimal("50000"));

        // 1. Missing token
        BusinessException missing = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("otp-k1", null, req));
        assertEquals("OTP_REQUIRED", missing.getErrorCode());

        // 2. Wrong scope (SAVING_SETTLE token used on TRANSFER)
        String wrongScopeToken = stepUp(CUST1_USER_ID, "customer1", "SAVING_SETTLE");
        BusinessException scopeEx = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("otp-k2", wrongScopeToken, req));
        assertEquals("INVALID_OTP_SCOPE", scopeEx.getErrorCode());

        // 3. Token issued for Customer 2 replayed by Customer 1
        String otherUserToken = stepUp(CUST2_USER_ID, "customer2", "TRANSFER");
        BusinessException userEx = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("otp-k3", otherUserToken, req));
        assertEquals("INVALID_OTP_TOKEN", userEx.getErrorCode());

        // 4. Valid token succeeds once, then replay on a second transfer is strictly rejected!
        String oneTimeToken = stepUp(CUST1_USER_ID, "customer1", "TRANSFER");
        ledgerService.internalTransfer("otp-k4", oneTimeToken, req);

        BusinessException replayEx = assertThrows(BusinessException.class, () ->
                ledgerService.internalTransfer("otp-k5", oneTimeToken, req));
        assertEquals("OTP_TOKEN_ALREADY_USED", replayEx.getErrorCode());
    }

    @Test
    void rbacProtection_blocksCustomerFromAllAdminOperationsAndSelfUnfreeze() {
        // Admin freezes Customer 1's account first
        asAdminMaker();
        UpdateAccountStatusRequest freezeReq = new UpdateAccountStatusRequest();
        freezeReq.setStatus(AccountStatus.FROZEN);
        ledgerService.updateAccountStatus(10L, freezeReq);

        // Switch to Customer 1
        asCustomer1();

        // Customer cannot unfreeze own FROZEN account
        UpdateAccountStatusRequest unfreezeReq = new UpdateAccountStatusRequest();
        unfreezeReq.setStatus(AccountStatus.ACTIVE);
        BusinessException unfreezeEx = assertThrows(BusinessException.class, () ->
                ledgerService.updateAccountStatus(10L, unfreezeReq));
        assertEquals(403, unfreezeEx.getHttpStatus());

        // Customer cannot call admin endpoints
        assertEquals(403, assertThrows(BusinessException.class, () ->
                ledgerService.adminListAccountRequests("ALL")).getHttpStatus());
        assertEquals(403, assertThrows(BusinessException.class, () ->
                ledgerService.fundInitialBalance(10L, "k", new InitialDepositRequest())).getHttpStatus());
        assertEquals(403, assertThrows(BusinessException.class, () ->
                ledgerService.createAdjustmentRequest(new CreateAdjustmentRequest())).getHttpStatus());
        assertEquals(403, assertThrows(BusinessException.class, () ->
                reconciliationService.reconcileAll()).getHttpStatus());
    }

    @Test
    void accountSoftClose_enforcesZeroBalanceNoPendingTransactionsAndProtectsSystemAccounts() {
        asAdminMaker();
        UpdateAccountStatusRequest closeReq = new UpdateAccountStatusRequest();
        closeReq.setStatus(AccountStatus.CLOSED);

        // 1. Cannot close SYSTEM account
        assertEquals("CANNOT_MODIFY_SYSTEM_ACCOUNT",
                assertThrows(BusinessException.class, () -> ledgerService.updateAccountStatus(1L, closeReq)).getErrorCode());

        // 2. Cannot close Customer 1's account because balance is 5,000,000 VND != 0
        assertEquals("NON_ZERO_BALANCE",
                assertThrows(BusinessException.class, () -> ledgerService.updateAccountStatus(10L, closeReq)).getErrorCode());

        // 3. Cannot close Customer 2's zero-balance account while a PENDING transaction exists
        Transaction pendingTx = Transaction.builder()
                .id(UUID.randomUUID())
                .referenceCode("TXN-PEND-1")
                .type(TransactionType.INTERNAL_TRANSFER)
                .status(TransactionStatus.PENDING)
                .destinationAccountId(11L)
                .amount(new BigDecimal("10000"))
                .build();
        transactions.put(pendingTx.getId(), pendingTx);
        assertEquals("HAS_PENDING_TRANSACTIONS",
                assertThrows(BusinessException.class, () -> ledgerService.updateAccountStatus(11L, closeReq)).getErrorCode());

        // 4. Once PENDING tx finishes and balance == 0, soft-close succeeds and hides account from lookup
        transactions.remove(pendingTx.getId());
        AccountDto closed = ledgerService.updateAccountStatus(11L, closeReq);
        assertEquals(AccountStatus.CLOSED, closed.getStatus());
        assertEquals(404, assertThrows(BusinessException.class, () ->
                ledgerService.lookupByAccountNumber("190200000002")).getHttpStatus());
    }

    @Test
    void accountOpeningWorkflow_preventsDuplicatePendingAndDuplicateApprove() {
        UUID newUserId = UUID.randomUUID();
        UUID newCustId = UUID.randomUUID();
        SecurityContext.set(UserPrincipal.builder()
                .userId(newUserId).customerId(newCustId).username("newcust").role(Role.CUSTOMER).build(), "127.0.0.1");

        AccountOpeningRequestDto createdReq = ledgerService.submitAccountOpeningRequest(new SubmitAccountOpeningRequest());
        assertEquals("PENDING", createdReq.getStatus());

        // Duplicate PENDING request rejected
        BusinessException dupPending = assertThrows(BusinessException.class, () ->
                ledgerService.submitAccountOpeningRequest(new SubmitAccountOpeningRequest()));
        assertEquals("REQUEST_ALREADY_PENDING", dupPending.getErrorCode());

        // Admin approves once -> creates ACTIVE PAYMENT account
        asAdminMaker();
        AccountOpeningRequestDto approved = ledgerService.adminApproveAccountRequest(createdReq.getId());
        assertEquals("APPROVED", approved.getStatus());
        assertNotNull(approved.getCreatedAccountNumber());

        // Second approval attempt rejected with 409 REQUEST_ALREADY_PROCESSED
        BusinessException dupApprove = assertThrows(BusinessException.class, () ->
                ledgerService.adminApproveAccountRequest(createdReq.getId()));
        assertEquals("REQUEST_ALREADY_PROCESSED", dupApprove.getErrorCode());
    }

    @Test
    void makerCheckerAdjustment_enforcesFourEyesPrincipleAndMaintainsFullSystemReconciliation() {
        // Admin Maker creates adjustment moving 200,000 VND from Customer 1 -> Customer 2
        asAdminMaker();
        CreateAdjustmentRequest createReq = new CreateAdjustmentRequest();
        createReq.setDebitAccountNumber("190200000001");
        createReq.setCreditAccountNumber("190200000002");
        createReq.setAmount(new BigDecimal("200000"));
        createReq.setReason("Điều chỉnh hạch toán nhầm");

        AdjustmentRequest adj = ledgerService.createAdjustmentRequest(createReq);
        assertEquals("PENDING", adj.getStatus());

        // Maker tries to self-approve -> strictly blocked by 4-Eyes Maker-Checker rule!
        ReviewAdjustmentRequest reviewBody = new ReviewAdjustmentRequest();
        reviewBody.setReviewNote("Tự duyệt");
        BusinessException selfApproveEx = assertThrows(BusinessException.class, () ->
                ledgerService.approveAdjustmentRequest(adj.getId(), "adj-idemp-1", reviewBody));
        assertEquals(403, selfApproveEx.getHttpStatus());

        // Independent Checker ('approver') approves -> succeeds!
        asAdminChecker();
        reviewBody.setReviewNote("Kiểm soát viên xác nhận hợp lệ");
        AdjustmentRequest approved = ledgerService.approveAdjustmentRequest(adj.getId(), "adj-idemp-2", reviewBody);
        assertEquals("APPROVED", approved.getStatus());
        assertEquals(0, new BigDecimal("4800000").compareTo(accounts.get(10L).getBalance()));
        assertEquals(0, new BigDecimal("200000").compareTo(accounts.get(11L).getBalance()));

        // Full ledger reconciliation must be 100% balanced & healthy
        ReconciliationReport report = reconciliationService.reconcileAll();
        assertTrue(report.isSystemBalanced(), "SUM(DEBIT) must equal SUM(CREDIT) and Asset/Expense == Customer Liability");
        assertTrue(report.isHealthy(), "All account stored balances must match computed ledger entry balances");
        assertEquals(0, report.getMismatchedAccountsCount());
    }

    @Test
    void internalLedgerController_rejectsMissingOrWrongInternalSecret() {
        InternalCheckSettleStatusRequest req = InternalCheckSettleStatusRequest.builder()
                .userId(CUST1_USER_ID).savingAccountId(99L).build();

        assertEquals(403, assertThrows(BusinessException.class, () ->
                internalController.checkSettleStatus(null, "SAVING_SETTLE:1", req)).getHttpStatus());
        assertEquals(403, assertThrows(BusinessException.class, () ->
                internalController.checkSettleStatus("WrongSecret", "SAVING_SETTLE:1", req)).getHttpStatus());
    }
}

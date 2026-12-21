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
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Simulates real PostgreSQL PESSIMISTIC_WRITE row locks + per-transaction Hibernate L1 Cache
 * to verify:
 * 1) Zero Double-Spend / Lost Update under high concurrency (even with strict L1 Cache identity semantics).
 * 2) Zero Deadlocks under bidirectional cross-transfers (A -> B and B -> A simultaneously).
 * 3) Concurrent duplicate Idempotency-Key serialization.
 * 4) Strict anti-IDOR & AccountType enforcement during savings settlement.
 */
class LedgerConcurrencyAndIdorHardeningTest {

    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CUST1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CUST2_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private JwtUtil jwtUtil;
    private AccountLedgerService ledgerService;
    private ReconciliationService reconciliationService;

    // Authoritative committed "PostgreSQL" table storage
    private final ConcurrentHashMap<Long, Account> committedAccounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ReentrantLock> rowLocks = new ConcurrentHashMap<>();

    // Per-thread simulated transaction context: Hibernate L1 Cache + held row locks
    private final ThreadLocal<Map<Long, Account>> txL1Cache = new ThreadLocal<>();
    private final ThreadLocal<List<ReentrantLock>> txHeldLocks = new ThreadLocal<>();

    private final Set<String> consumedJtis = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Transaction> committedTransactions = new ConcurrentHashMap<>();
    private final List<LedgerEntry> committedEntries = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, IdempotencyRecord> committedIdemp = new ConcurrentHashMap<>();

    private final AtomicLong accSeq = new AtomicLong(100);
    private final AtomicLong entrySeq = new AtomicLong(1);
    private final AtomicLong idempSeq = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
        jwtUtil = new JwtUtil("ConcurrencyHardeningJwtSecretKey2026Secure!");

        committedAccounts.clear();
        rowLocks.clear();
        consumedJtis.clear();
        committedTransactions.clear();
        committedEntries.clear();
        committedIdemp.clear();

        putCommittedAccount(1L, LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER, null,
                "SYSTEM_CASH_VAULT", AccountType.SYSTEM, NormalBalance.DEBIT, AccountStatus.ACTIVE, "0.0000");
        putCommittedAccount(2L, LedgerPostingEngine.SYSTEM_INTEREST_EXPENSE_NUMBER, null,
                "SYSTEM_INTEREST_EXPENSE", AccountType.SYSTEM, NormalBalance.DEBIT, AccountStatus.ACTIVE, "0.0000");
        putCommittedAccount(10L, "190200000001", CUST1_ID,
                "NGUYEN VAN AN", AccountType.PAYMENT, NormalBalance.CREDIT, AccountStatus.ACTIVE, "0.0000");
        putCommittedAccount(11L, "190200000002", CUST2_ID,
                "TRAN THI BINH", AccountType.PAYMENT, NormalBalance.CREDIT, AccountStatus.ACTIVE, "0.0000");

        AccountRepository accountRepo = mock(AccountRepository.class);

        // Scalar ID projection: does NOT populate Hibernate L1 Cache!
        when(accountRepo.findIdByAccountNumber(anyString())).thenAnswer(i -> {
            String num = i.getArgument(0);
            return committedAccounts.values().stream()
                    .filter(a -> a.getAccountNumber().equals(num))
                    .map(Account::getId)
                    .findFirst();
        });

        // Unlocked findById / findByAccountNumber: populates ThreadLocal L1 Cache WITHOUT holding DB row lock!
        // (If production code accidentally called this before findByIdForUpdate, L1 cache would freeze a stale balance!)
        when(accountRepo.findById(anyLong())).thenAnswer(i -> {
            Long id = i.getArgument(0);
            Map<Long, Account> l1 = txL1Cache.get();
            if (l1 != null && l1.containsKey(id)) {
                return Optional.of(l1.get(id));
            }
            Account dbRow = committedAccounts.get(id);
            if (dbRow == null) return Optional.empty();
            Account copy = copyAccount(dbRow);
            if (l1 != null) l1.put(id, copy);
            return Optional.of(copy);
        });
        when(accountRepo.findByAccountNumber(anyString())).thenAnswer(i -> {
            String num = i.getArgument(0);
            Optional<Account> found = committedAccounts.values().stream()
                    .filter(a -> a.getAccountNumber().equals(num))
                    .findFirst();
            if (found.isEmpty()) return Optional.empty();
            Account copy = copyAccount(found.get());
            Map<Long, Account> l1 = txL1Cache.get();
            if (l1 != null) {
                return Optional.of(l1.computeIfAbsent(copy.getId(), k -> copy));
            }
            return Optional.of(copy);
        });

        // PESSIMISTIC_WRITE findByIdForUpdate: acquires real per-row lock, THEN returns existing L1 cached instance
        // if already present in L1 cache (exact Hibernate L1 Persistence Context behavior!), otherwise fresh DB snapshot.
        when(accountRepo.findByIdForUpdate(anyLong())).thenAnswer(i -> {
            Long id = i.getArgument(0);
            ReentrantLock lock = rowLocks.computeIfAbsent(id, k -> new ReentrantLock());
            List<ReentrantLock> held = txHeldLocks.get();
            if (held != null && !held.contains(lock)) {
                if (!lock.tryLock(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("DEADLOCK DETECTED waiting for row lock on account ID=" + id);
                }
                held.add(lock);
            }
            Map<Long, Account> l1 = txL1Cache.get();
            if (l1 != null && l1.containsKey(id)) {
                return Optional.of(l1.get(id));
            }
            Account dbRow = committedAccounts.get(id);
            if (dbRow == null) return Optional.empty();
            Account freshCopy = copyAccount(dbRow);
            if (l1 != null) l1.put(id, freshCopy);
            return Optional.of(freshCopy);
        });

        when(accountRepo.findByUserIdOrderByIdAsc(any(UUID.class))).thenAnswer(i ->
                committedAccounts.values().stream()
                        .filter(a -> i.getArgument(0).equals(a.getUserId()))
                        .map(LedgerConcurrencyAndIdorHardeningTest::copyAccount)
                        .sorted(Comparator.comparing(Account::getId))
                        .toList());
        when(accountRepo.findAllByOrderByIdAsc()).thenAnswer(i ->
                committedAccounts.values().stream()
                        .map(LedgerConcurrencyAndIdorHardeningTest::copyAccount)
                        .sorted(Comparator.comparing(Account::getId))
                        .toList());
        when(accountRepo.existsByAccountNumber(anyString())).thenAnswer(i ->
                committedAccounts.values().stream().anyMatch(a -> a.getAccountNumber().equals(i.getArgument(0))));

        when(accountRepo.save(any(Account.class))).thenAnswer(i -> stageOrSaveAccount(i.getArgument(0)));
        when(accountRepo.saveAndFlush(any(Account.class))).thenAnswer(i -> stageOrSaveAccount(i.getArgument(0)));
        when(accountRepo.saveAll(any())).thenAnswer(i -> {
            List<Account> out = new ArrayList<>();
            for (Account a : i.<Iterable<Account>>getArgument(0)) {
                out.add(stageOrSaveAccount(a));
            }
            return out;
        });

        ConsumedStepUpTokenRepository stepUpRepo = mock(ConsumedStepUpTokenRepository.class);
        when(stepUpRepo.existsByJti(anyString())).thenAnswer(i -> consumedJtis.contains(i.<String>getArgument(0)));
        when(stepUpRepo.saveAndFlush(any(ConsumedStepUpToken.class))).thenAnswer(i -> {
            ConsumedStepUpToken t = i.getArgument(0);
            if (!consumedJtis.add(t.getJti())) {
                throw new org.springframework.dao.DataIntegrityViolationException("Duplicate JTI");
            }
            return t;
        });

        TransactionRepository txRepo = mock(TransactionRepository.class);
        when(txRepo.save(any(Transaction.class))).thenAnswer(i -> {
            Transaction t = i.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            t.prePersist();
            committedTransactions.put(t.getId(), t);
            return t;
        });
        when(txRepo.findFirstBySourceAccountIdAndTypeAndStatusOrderByCreatedAtDesc(anyLong(), any(), any()))
                .thenReturn(Optional.empty());

        LedgerEntryRepository entryRepo = mock(LedgerEntryRepository.class);
        when(entryRepo.save(any(LedgerEntry.class))).thenAnswer(i -> {
            LedgerEntry e = i.getArgument(0);
            if (e.getId() == null) e.setId(entrySeq.getAndIncrement());
            committedEntries.add(e);
            return e;
        });
        when(entryRepo.sumByEntryType(any(EntryType.class))).thenAnswer(i -> {
            EntryType type = i.getArgument(0);
            synchronized (committedEntries) {
                return committedEntries.stream()
                        .filter(e -> e.getEntryType() == type)
                        .map(LedgerEntry::getAmount)
                        .reduce(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), BigDecimal::add);
            }
        });
        when(entryRepo.sumGroupedByAccountAndEntryType()).thenAnswer(i -> {
            Map<String, BigDecimal> grouped = new LinkedHashMap<>();
            synchronized (committedEntries) {
                for (LedgerEntry e : committedEntries) {
                    grouped.merge(e.getAccountId() + "|" + e.getEntryType().name(), e.getAmount(), BigDecimal::add);
                }
            }
            List<Object[]> rows = new ArrayList<>();
            for (Map.Entry<String, BigDecimal> ge : grouped.entrySet()) {
                String[] parts = ge.getKey().split("\\|");
                rows.add(new Object[]{Long.parseLong(parts[0]), EntryType.valueOf(parts[1]), ge.getValue()});
            }
            return rows;
        });

        IdempotencyRecordRepository idempRepo = mock(IdempotencyRecordRepository.class);
        when(idempRepo.findByIdempotencyKeyAndActorId(anyString(), anyString())).thenAnswer(i ->
                Optional.ofNullable(committedIdemp.get(i.getArgument(0) + "|" + i.getArgument(1))));
        when(idempRepo.saveAndFlush(any(IdempotencyRecord.class))).thenAnswer(i -> {
            IdempotencyRecord r = i.getArgument(0);
            if (r.getId() == null) r.setId(idempSeq.getAndIncrement());
            r.prePersist();
            committedIdemp.put(r.getIdempotencyKey() + "|" + r.getActorId(), r);
            return r;
        });

        AuditClient noOpAudit = new AuditClient("http://127.0.0.1:0", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {}
        };
        CustomerDirectoryClient noOpCust = new CustomerDirectoryClient(objectMapper, "http://127.0.0.1:0", "sec") {
            @Override
            public Map<UUID, CustomerSummaryDto> batchByCustomerIds(Collection<UUID> customerIds) {
                return Map.of();
            }
        };

        IdempotencyService idempService = new IdempotencyService(idempRepo, objectMapper);
        LedgerPostingEngine postingEngine = new LedgerPostingEngine(accountRepo, txRepo, entryRepo);
        ledgerService = new AccountLedgerService(
                accountRepo,
                mock(AccountOpeningRequestRepository.class),
                mock(AdjustmentRequestRepository.class),
                stepUpRepo,
                txRepo,
                entryRepo,
                postingEngine,
                idempService,
                noOpCust,
                jwtUtil,
                noOpAudit
        );
        reconciliationService = new ReconciliationService(accountRepo, entryRepo, noOpCust);
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    private Account stageOrSaveAccount(Account a) {
        if (a.getId() == null) {
            a.setId(accSeq.getAndIncrement());
            a.prePersist();
            rowLocks.putIfAbsent(a.getId(), new ReentrantLock());
        } else {
            a.preUpdate();
        }
        Map<Long, Account> l1 = txL1Cache.get();
        if (l1 != null) {
            l1.put(a.getId(), a);
        } else {
            committedAccounts.put(a.getId(), copyAccount(a));
        }
        return a;
    }

    private <T> T runInSimulatedDbTransaction(UserPrincipal principal, Callable<T> txWork) throws Exception {
        Map<Long, Account> l1 = new LinkedHashMap<>();
        List<ReentrantLock> held = new ArrayList<>();
        txL1Cache.set(l1);
        txHeldLocks.set(held);
        SecurityContext.set(principal, "127.0.0.1");
        boolean committed = false;
        try {
            T result = txWork.call();
            // Commit modified L1 entities to authoritative DB store BEFORE releasing row locks!
            for (Account dirty : l1.values()) {
                committedAccounts.put(dirty.getId(), copyAccount(dirty));
            }
            committed = true;
            return result;
        } finally {
            if (!committed) {
                l1.clear();
            }
            for (int i = held.size() - 1; i >= 0; i--) {
                held.get(i).unlock();
            }
            txL1Cache.remove();
            txHeldLocks.remove();
            SecurityContext.clear();
        }
    }

    private void putCommittedAccount(Long id, String num, UUID userId, String name,
                                     AccountType type, NormalBalance nb, AccountStatus st, String bal) {
        committedAccounts.put(id, Account.builder()
                .id(id).accountNumber(num).userId(userId).accountName(name)
                .accountType(type).normalBalance(nb).status(st)
                .balance(new BigDecimal(bal)).currency("VND")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build());
        rowLocks.put(id, new ReentrantLock());
    }

    private static Account copyAccount(Account s) {
        return Account.builder()
                .id(s.getId()).accountNumber(s.getAccountNumber()).userId(s.getUserId())
                .customerId(s.getCustomerId()).accountName(s.getAccountName())
                .accountType(s.getAccountType()).normalBalance(s.getNormalBalance())
                .status(s.getStatus()).balance(s.getBalance()).currency(s.getCurrency())
                .interestRate(s.getInterestRate()).termMonths(s.getTermMonths())
                .closedAt(s.getClosedAt()).createdAt(s.getCreatedAt()).updatedAt(s.getUpdatedAt())
                .build();
    }

    private void fundAccount(Long accountId, String amount, String key) throws Exception {
        UserPrincipal admin = UserPrincipal.builder().userId(ADMIN_ID).username("admin").role(Role.ADMIN).build();
        runInSimulatedDbTransaction(admin, () -> {
            InitialDepositRequest req = new InitialDepositRequest();
            req.setAmount(new BigDecimal(amount));
            return ledgerService.fundInitialBalance(accountId, key, req);
        });
    }

    @Test
    void concurrentTransfers_preventDoubleSpendAndLostUpdateWithHibernateL1CacheSemantics() throws Exception {
        // Fund Customer 1 with exactly 1,000,000 VND
        fundAccount(10L, "1000000", "fund-1m");

        int threadCount = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch startGun = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger insufficientCount = new AtomicInteger(0);

        UserPrincipal cust1 = UserPrincipal.builder().userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build();

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                startGun.await();
                String otp = jwtUtil.generateStepUpToken(CUST1_ID, "customer1", Role.CUSTOMER, "TRANSFER", 180);
                InternalTransferRequest req = new InternalTransferRequest();
                req.setSourceAccountId(10L);
                req.setDestinationAccountNumber("190200000002");
                req.setAmount(new BigDecimal("600000"));
                try {
                    runInSimulatedDbTransaction(cust1, () ->
                            ledgerService.internalTransfer("race-tx-" + idx, otp, req));
                    successCount.incrementAndGet();
                } catch (BusinessException be) {
                    if ("INSUFFICIENT_BALANCE".equals(be.getErrorCode())) {
                        insufficientCount.incrementAndGet();
                    } else {
                        throw be;
                    }
                }
                return null;
            }));
        }

        ready.await();
        startGun.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(1, successCount.get(), "Strictly 1 of 10 concurrent 600k transfers from a 1M balance may succeed!");
        assertEquals(9, insufficientCount.get(), "Remaining 9 concurrent transfers must fail with INSUFFICIENT_BALANCE");
        assertEquals(0, new BigDecimal("400000").compareTo(committedAccounts.get(10L).getBalance()),
                "Customer 1 final balance must be 400,000 VND (zero Double-Spend / Lost Update)");
        assertEquals(0, new BigDecimal("600000").compareTo(committedAccounts.get(11L).getBalance()));
    }

    @Test
    void bidirectionalCrossTransfers_neverDeadlockAndMaintainPerfectReconciliation() throws Exception {
        fundAccount(10L, "5000000", "fund-a");
        fundAccount(11L, "5000000", "fund-b");

        int totalTasks = 20;
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch startGun = new CountDownLatch(1);

        UserPrincipal cust1 = UserPrincipal.builder().userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build();
        UserPrincipal cust2 = UserPrincipal.builder().userId(CUST2_ID).username("customer2").role(Role.CUSTOMER).build();

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < totalTasks; i++) {
            final int idx = i;
            final boolean aToB = (i % 2 == 0);
            futures.add(pool.submit(() -> {
                startGun.await();
                if (aToB) {
                    String otp = jwtUtil.generateStepUpToken(CUST1_ID, "customer1", Role.CUSTOMER, "TRANSFER", 180);
                    InternalTransferRequest req = new InternalTransferRequest();
                    req.setSourceAccountId(10L);
                    req.setDestinationAccountNumber("190200000002");
                    req.setAmount(new BigDecimal("100000"));
                    runInSimulatedDbTransaction(cust1, () -> ledgerService.internalTransfer("ab-" + idx, otp, req));
                } else {
                    String otp = jwtUtil.generateStepUpToken(CUST2_ID, "customer2", Role.CUSTOMER, "TRANSFER", 180);
                    InternalTransferRequest req = new InternalTransferRequest();
                    req.setSourceAccountId(11L);
                    req.setDestinationAccountNumber("190200000001");
                    req.setAmount(new BigDecimal("100000"));
                    runInSimulatedDbTransaction(cust2, () -> ledgerService.internalTransfer("ba-" + idx, otp, req));
                }
                return null;
            }));
        }

        startGun.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS); // Fails immediately if ascending lock order was violated!
        }
        pool.shutdown();

        // 10 transfers A->B of 100k and 10 transfers B->A of 100k => both end back at 5,000,000 VND!
        assertEquals(0, new BigDecimal("5000000").compareTo(committedAccounts.get(10L).getBalance()));
        assertEquals(0, new BigDecimal("5000000").compareTo(committedAccounts.get(11L).getBalance()));

        UserPrincipal admin = UserPrincipal.builder().userId(ADMIN_ID).username("admin").role(Role.ADMIN).build();
        ReconciliationReport report = runInSimulatedDbTransaction(admin, () -> reconciliationService.reconcileAll());
        assertTrue(report.isHealthy());
        assertTrue(report.isSystemBalanced());
    }

    @Test
    void concurrentDuplicateIdempotencyKey_executesStrictlyOnceAndReturnsIdenticalTransaction() throws Exception {
        fundAccount(10L, "2000000", "fund-dup-idemp");

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGun = new CountDownLatch(1);
        UserPrincipal cust1 = UserPrincipal.builder().userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build();
        String sharedOtp = jwtUtil.generateStepUpToken(CUST1_ID, "customer1", Role.CUSTOMER, "TRANSFER", 180);

        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                startGun.await();
                InternalTransferRequest req = new InternalTransferRequest();
                req.setSourceAccountId(10L);
                req.setDestinationAccountNumber("190200000002");
                req.setAmount(new BigDecimal("500000"));
                req.setDescription("Same idempotent request");
                TransactionDetailResponse res = runInSimulatedDbTransaction(cust1, () ->
                        ledgerService.internalTransfer("SHARED-IDEMP-KEY-001", sharedOtp, req));
                return res.getTransaction().getReferenceCode();
            }));
        }

        startGun.countDown();
        Set<String> refCodes = new HashSet<>();
        for (Future<String> f : futures) {
            refCodes.add(f.get(10, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertEquals(1, refCodes.size(), "All 8 concurrent threads with same Idempotency-Key must receive the single referenceCode");
        assertEquals(0, new BigDecimal("1500000").compareTo(committedAccounts.get(10L).getBalance()),
                "Balance must be debited strictly ONCE (500,000 VND)");
    }

    @Test
    void internalSettleSaving_blocksIdorToOtherUserBlocksSystemAndSavingsAccountsAndAllowsOwnActivePayment() throws Exception {
        fundAccount(10L, "3000000", "fund-for-saving");
        UserPrincipal cust1 = UserPrincipal.builder().userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build();

        // Open a real 1,000,000 VND saving account for Customer 1
        InternalOpenSavingLedgerResponse opened = runInSimulatedDbTransaction(cust1, () ->
                ledgerService.internalOpenAndFundSaving("SAVING_OPEN:dep-1",
                        InternalOpenSavingLedgerRequest.builder()
                                .userId(CUST1_ID)
                                .sourcePaymentAccountId(10L)
                                .accountName("customer1")
                                .principalAmount(new BigDecimal("1000000"))
                                .annualInterestRate(new BigDecimal("0.060000"))
                                .termMonths(6)
                                .depositNumber("STK-HARDEN-01")
                                .build()));

        Long savingAccId = opened.getSavingAccountId();

        // 1. Attack A (IDOR): Attempt to settle Customer 1's saving deposit into Customer 2's PAYMENT account (11L) -> 403 FORBIDDEN!
        BusinessException idorOtherUser = assertThrows(BusinessException.class, () ->
                runInSimulatedDbTransaction(cust1, () ->
                        ledgerService.internalSettleSaving("SAVING_SETTLE:attack-other-user",
                                InternalSettleSavingLedgerRequest.builder()
                                        .userId(CUST1_ID)
                                        .savingAccountId(savingAccId)
                                        .destinationPaymentAccountId(11L) // Customer 2's account!
                                        .principalAmount(new BigDecimal("1000000"))
                                        .interestAmount(new BigDecimal("30000"))
                                        .depositNumber("STK-HARDEN-01")
                                        .build())));
        assertEquals(403, idorOtherUser.getHttpStatus());

        // 2. Attack B (AccountType tampering): Attempt to settle into SYSTEM_CASH_VAULT (1L) -> 400 INVALID_DESTINATION_ACCOUNT_TYPE!
        BusinessException sysAccAttack = assertThrows(BusinessException.class, () ->
                runInSimulatedDbTransaction(cust1, () ->
                        ledgerService.internalSettleSaving("SAVING_SETTLE:attack-system-acc",
                                InternalSettleSavingLedgerRequest.builder()
                                        .userId(CUST1_ID)
                                        .savingAccountId(savingAccId)
                                        .destinationPaymentAccountId(1L) // SYSTEM account!
                                        .principalAmount(new BigDecimal("1000000"))
                                        .interestAmount(new BigDecimal("30000"))
                                        .depositNumber("STK-HARDEN-01")
                                        .build())));
        assertEquals("INVALID_DESTINATION_ACCOUNT_TYPE", sysAccAttack.getErrorCode());

        // 3. Attack C (FROZEN own destination account): -> 400 INACTIVE_DESTINATION_ACCOUNT!
        committedAccounts.get(10L).setStatus(AccountStatus.FROZEN);
        BusinessException frozenDest = assertThrows(BusinessException.class, () ->
                runInSimulatedDbTransaction(cust1, () ->
                        ledgerService.internalSettleSaving("SAVING_SETTLE:attack-frozen-dest",
                                InternalSettleSavingLedgerRequest.builder()
                                        .userId(CUST1_ID)
                                        .savingAccountId(savingAccId)
                                        .destinationPaymentAccountId(10L)
                                        .principalAmount(new BigDecimal("1000000"))
                                        .interestAmount(new BigDecimal("30000"))
                                        .depositNumber("STK-HARDEN-01")
                                        .build())));
        assertEquals("INACTIVE_DESTINATION_ACCOUNT", frozenDest.getErrorCode());

        // 4. Legitimate settlement into Customer 1's own ACTIVE PAYMENT account (10L) -> Succeeds & reconciles 100%!
        committedAccounts.get(10L).setStatus(AccountStatus.ACTIVE);
        InternalSettleSavingLedgerResponse settled = runInSimulatedDbTransaction(cust1, () ->
                ledgerService.internalSettleSaving("SAVING_SETTLE:legit-1",
                        InternalSettleSavingLedgerRequest.builder()
                                .userId(CUST1_ID)
                                .savingAccountId(savingAccId)
                                .destinationPaymentAccountId(10L)
                                .principalAmount(new BigDecimal("1000000"))
                                .interestAmount(new BigDecimal("30000"))
                                .depositNumber("STK-HARDEN-01")
                                .build()));

        assertEquals(0, new BigDecimal("1030000").compareTo(settled.getTotalPaidOut()));
        assertEquals(0, new BigDecimal("3030000").compareTo(committedAccounts.get(10L).getBalance()));
        assertEquals(AccountStatus.CLOSED, committedAccounts.get(savingAccId).getStatus());

        UserPrincipal admin = UserPrincipal.builder().userId(ADMIN_ID).username("admin").role(Role.ADMIN).build();
        ReconciliationReport report = runInSimulatedDbTransaction(admin, () -> reconciliationService.reconcileAll());
        assertTrue(report.isHealthy());
        assertTrue(report.isSystemBalanced());
    }
}

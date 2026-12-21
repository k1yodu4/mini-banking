package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class IdempotencyAndSagaLedgerTest {

    private ObjectMapper objectMapper;
    private IdempotencyRecordRepository idempRepo;
    private AccountRepository accountRepo;
    private TransactionRepository txRepo;
    private LedgerEntryRepository entryRepo;
    private IdempotencyService idempotencyService;
    private LedgerPostingEngine postingEngine;
    private AccountLedgerService accountLedgerService;

    private final Map<String, IdempotencyRecord> idempStore = new ConcurrentHashMap<>();
    private final Map<Long, Account> accountStore = new ConcurrentHashMap<>();
    private final Map<UUID, Transaction> txStore = new ConcurrentHashMap<>();
    private final List<LedgerEntry> entryStore = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong accountIdSeq = new AtomicLong(10);
    private final AtomicLong entryIdSeq = new AtomicLong(1);
    private final AtomicLong idempIdSeq = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().findAndAddModules().build();
        idempStore.clear();
        accountStore.clear();
        txStore.clear();
        entryStore.clear();

        idempRepo = mock(IdempotencyRecordRepository.class);
        when(idempRepo.findByIdempotencyKeyAndActorId(anyString(), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0) + "|" + inv.getArgument(1);
            return Optional.ofNullable(idempStore.get(key));
        });
        when(idempRepo.saveAndFlush(any(IdempotencyRecord.class))).thenAnswer(inv -> {
            IdempotencyRecord rec = inv.getArgument(0);
            if (rec.getId() == null) {
                rec.setId(idempIdSeq.getAndIncrement());
            }
            rec.prePersist();
            idempStore.put(rec.getIdempotencyKey() + "|" + rec.getActorId(), rec);
            return rec;
        });

        accountRepo = mock(AccountRepository.class);
        when(accountRepo.findById(anyLong())).thenAnswer(inv -> Optional.ofNullable(accountStore.get(inv.<Long>getArgument(0))));
        when(accountRepo.findByIdForUpdate(anyLong())).thenAnswer(inv -> Optional.ofNullable(accountStore.get(inv.<Long>getArgument(0))));
        when(accountRepo.existsByAccountNumber(anyString())).thenAnswer(inv ->
                accountStore.values().stream().anyMatch(a -> a.getAccountNumber().equals(inv.getArgument(0))));
        when(accountRepo.save(any(Account.class))).thenAnswer(inv -> {
            Account a = inv.getArgument(0);
            if (a.getId() == null) {
                a.setId(accountIdSeq.getAndIncrement());
                a.prePersist();
            } else {
                a.preUpdate();
            }
            accountStore.put(a.getId(), a);
            return a;
        });
        when(accountRepo.saveAndFlush(any(Account.class))).thenAnswer(inv -> accountRepo.save(inv.getArgument(0)));
        when(accountRepo.saveAll(any())).thenAnswer(inv -> {
            Iterable<Account> list = inv.getArgument(0);
            List<Account> res = new ArrayList<>();
            for (Account a : list) {
                if (a.getId() == null) {
                    a.setId(accountIdSeq.getAndIncrement());
                    a.prePersist();
                } else {
                    a.preUpdate();
                }
                accountStore.put(a.getId(), a);
                res.add(a);
            }
            return res;
        });

        txRepo = mock(TransactionRepository.class);
        when(txRepo.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction tx = inv.getArgument(0);
            if (tx.getId() == null) {
                tx.setId(UUID.randomUUID());
            }
            tx.prePersist();
            txStore.put(tx.getId(), tx);
            return tx;
        });
        when(txRepo.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(txStore.get(inv.<UUID>getArgument(0))));
        when(txRepo.findFirstBySourceAccountIdAndTypeAndStatusOrderByCreatedAtDesc(anyLong(), any(), any()))
                .thenAnswer(inv -> {
                    Long srcId = inv.getArgument(0);
                    TransactionType type = inv.getArgument(1);
                    TransactionStatus st = inv.getArgument(2);
                    return txStore.values().stream()
                            .filter(t -> Objects.equals(t.getSourceAccountId(), srcId) && t.getType() == type && t.getStatus() == st)
                            .findFirst();
                });

        entryRepo = mock(LedgerEntryRepository.class);
        when(entryRepo.save(any(LedgerEntry.class))).thenAnswer(inv -> {
            LedgerEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(entryIdSeq.getAndIncrement());
            }
            entryStore.add(e);
            return e;
        });

        JwtUtil realJwtUtil = new JwtUtil("TestSecretKeyForUnitTesting2026SecureLab!");
        AuditClient noOpAudit = new AuditClient("http://localhost:8085", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {
                // no-op in unit tests
            }
        };
        CustomerDirectoryClient noOpCustClient = new CustomerDirectoryClient(
                objectMapper, "http://localhost:8082", "sec");

        idempotencyService = new IdempotencyService(idempRepo, objectMapper);
        postingEngine = new LedgerPostingEngine(accountRepo, txRepo, entryRepo);
        accountLedgerService = new AccountLedgerService(
                accountRepo,
                mock(AccountOpeningRequestRepository.class),
                mock(AdjustmentRequestRepository.class),
                mock(ConsumedStepUpTokenRepository.class),
                txRepo,
                entryRepo,
                postingEngine,
                idempotencyService,
                noOpCustClient,
                realJwtUtil,
                noOpAudit
        );
    }

    @Test
    void canonicalHash_isDeterministicAcrossBigDecimalScalesAndIgnoresStepUpJtiAndAccountName() {
        UUID userId = UUID.randomUUID();

        InternalOpenSavingLedgerRequest open1 = InternalOpenSavingLedgerRequest.builder()
                .userId(userId)
                .sourcePaymentAccountId(5L)
                .accountName("customer1")
                .principalAmount(new BigDecimal("500000"))
                .annualInterestRate(new BigDecimal("0.055"))
                .termMonths(6)
                .depositNumber("STK-20261214-123456")
                .build();

        InternalOpenSavingLedgerRequest open2 = InternalOpenSavingLedgerRequest.builder()
                .userId(userId)
                .sourcePaymentAccountId(5L)
                .accountName("NGUYEN VAN AN")
                .principalAmount(new BigDecimal("500000.0000"))
                .annualInterestRate(new BigDecimal("0.055000"))
                .termMonths(6)
                .depositNumber("STK-20261214-123456")
                .build();

        assertEquals(
                idempotencyService.computeHash("INTERNAL_SAVING_OPEN", open1),
                idempotencyService.computeHash("INTERNAL_SAVING_OPEN", open2),
                "Normalized BigDecimal scales and @IdempotencyIgnore accountName must produce identical hash"
        );

        InternalSettleSavingLedgerRequest settle1 = InternalSettleSavingLedgerRequest.builder()
                .userId(userId)
                .savingAccountId(11L)
                .destinationPaymentAccountId(5L)
                .principalAmount(new BigDecimal("1000000"))
                .interestAmount(new BigDecimal("27123.2877"))
                .depositNumber("STK-20261214-123456")
                .stepUpJti("otp-jti-first-attempt")
                .build();

        InternalSettleSavingLedgerRequest settle2 = InternalSettleSavingLedgerRequest.builder()
                .userId(userId)
                .savingAccountId(11L)
                .destinationPaymentAccountId(5L)
                .principalAmount(new BigDecimal("1000000.0000"))
                .interestAmount(new BigDecimal("27123.287700"))
                .depositNumber("STK-20261214-123456")
                .stepUpJti("otp-jti-second-attempt-after-timeout")
                .build();

        assertEquals(
                idempotencyService.computeHash("INTERNAL_SAVING_SETTLE", settle1),
                idempotencyService.computeHash("INTERNAL_SAVING_SETTLE", settle2),
                "Fresh OTP stepUpJti on retry must not alter idempotency requestHash"
        );

        InternalSettleSavingLedgerRequest settleDifferentAmount = InternalSettleSavingLedgerRequest.builder()
                .userId(userId)
                .savingAccountId(11L)
                .destinationPaymentAccountId(5L)
                .principalAmount(new BigDecimal("2000000"))
                .interestAmount(new BigDecimal("27123.2877"))
                .depositNumber("STK-20261214-123456")
                .stepUpJti("otp-jti-second-attempt-after-timeout")
                .build();

        assertNotEquals(
                idempotencyService.computeHash("INTERNAL_SAVING_SETTLE", settle1),
                idempotencyService.computeHash("INTERNAL_SAVING_SETTLE", settleDifferentAmount),
                "Mutated financial principalAmount must produce different hash"
        );
    }

    @Test
    void compensateOpenSaving_refundsPrincipalClosesOrphanSavingAndRemainsBalancedAndIdempotent() {
        UUID userId = UUID.randomUUID();
        Account paymentAcc = Account.builder()
                .id(5L)
                .accountNumber("190200000001")
                .userId(userId)
                .accountName("CUSTOMER ONE")
                .accountType(AccountType.PAYMENT)
                .normalBalance(NormalBalance.CREDIT)
                .status(AccountStatus.ACTIVE)
                .balance(new BigDecimal("5000000.0000"))
                .currency("VND")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        accountStore.put(5L, paymentAcc);

        String openKey = "SAVING_OPEN:" + UUID.randomUUID();
        InternalOpenSavingLedgerRequest openReq = InternalOpenSavingLedgerRequest.builder()
                .userId(userId)
                .sourcePaymentAccountId(5L)
                .accountName("customer1")
                .principalAmount(new BigDecimal("1500000.0000"))
                .annualInterestRate(new BigDecimal("0.060000"))
                .termMonths(6)
                .depositNumber("STK-20261214-888999")
                .build();

        InternalOpenSavingLedgerResponse openRes = accountLedgerService.internalOpenAndFundSaving(openKey, openReq);
        assertEquals(0, new BigDecimal("3500000.0000").compareTo(accountStore.get(5L).getBalance()));
        Account savingAcc = accountStore.get(openRes.getSavingAccountId());
        assertNotNull(savingAcc);
        assertEquals(0, new BigDecimal("1500000.0000").compareTo(savingAcc.getBalance()));
        assertEquals(AccountStatus.ACTIVE, savingAcc.getStatus());

        // Even if the customer's payment account gets FROZEN right after debit, Saga compensation must still refund!
        paymentAcc.setStatus(AccountStatus.FROZEN);

        InternalCompensateOpenSavingRequest compReq = InternalCompensateOpenSavingRequest.builder()
                .userId(userId)
                .depositNumber("STK-20261214-888999")
                .reason("Simulated saving-service DB crash after ledger open")
                .build();

        InternalCompensateOpenSavingResponse compRes1 = accountLedgerService.internalCompensateOpenSaving(openKey, compReq);
        assertEquals("COMPENSATED", compRes1.getOutcome());
        assertEquals(0, new BigDecimal("5000000.0000").compareTo(accountStore.get(5L).getBalance()),
                "Customer payment account balance must be 100% restored");
        assertEquals(0, BigDecimal.ZERO.compareTo(accountStore.get(openRes.getSavingAccountId()).getBalance()),
                "Orphan saving account balance must be drained to 0");
        assertEquals(AccountStatus.CLOSED, accountStore.get(openRes.getSavingAccountId()).getStatus(),
                "Orphan saving account must be soft-closed");

        // Duplicate compensation call from background scheduler must be a strict no-op replay
        InternalCompensateOpenSavingResponse compRes2 = accountLedgerService.internalCompensateOpenSaving(openKey, compReq);
        assertEquals("COMPENSATED", compRes2.getOutcome());
        assertEquals(compRes1.getCompensationTransactionId(), compRes2.getCompensationTransactionId());
        assertEquals(0, new BigDecimal("5000000.0000").compareTo(accountStore.get(5L).getBalance()));

        // Double-entry invariant: SUM(DEBIT) == SUM(CREDIT)
        BigDecimal totalDebits = entryStore.stream()
                .filter(e -> e.getEntryType() == EntryType.DEBIT)
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalCredits = entryStore.stream()
                .filter(e -> e.getEntryType() == EntryType.CREDIT)
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, totalDebits.compareTo(totalCredits), "Double-entry ledger must remain strictly balanced");

        // Late replay of compensated openKey must be rejected with SAGA_ALREADY_COMPENSATED
        BusinessException lateEx = assertThrows(BusinessException.class,
                () -> accountLedgerService.internalOpenAndFundSaving(openKey, openReq));
        assertEquals("SAGA_ALREADY_COMPENSATED", lateEx.getErrorCode());
    }

    @Test
    void compensateOpenSaving_writesTombstoneWhenOpenNeverArrivedAndBlocksDelayedOpenPacket() {
        UUID userId = UUID.randomUUID();
        Account paymentAcc = Account.builder()
                .id(5L)
                .accountNumber("190200000001")
                .userId(userId)
                .accountName("CUSTOMER ONE")
                .accountType(AccountType.PAYMENT)
                .normalBalance(NormalBalance.CREDIT)
                .status(AccountStatus.ACTIVE)
                .balance(new BigDecimal("5000000.0000"))
                .currency("VND")
                .build();
        accountStore.put(5L, paymentAcc);

        String openKey = "SAVING_OPEN:" + UUID.randomUUID();
        InternalCompensateOpenSavingResponse tombstone = accountLedgerService.internalCompensateOpenSaving(
                openKey,
                InternalCompensateOpenSavingRequest.builder()
                        .userId(userId)
                        .depositNumber("STK-20261214-777111")
                        .reason("Connect timeout before packet arrived")
                        .build()
        );
        assertEquals("ABORTED_BEFORE_EXECUTION", tombstone.getOutcome());

        // Delayed /savings/open packet finally arrives after compensation wrote tombstone
        InternalOpenSavingLedgerRequest delayedOpen = InternalOpenSavingLedgerRequest.builder()
                .userId(userId)
                .sourcePaymentAccountId(5L)
                .accountName("customer1")
                .principalAmount(new BigDecimal("1000000.0000"))
                .annualInterestRate(new BigDecimal("0.060000"))
                .termMonths(6)
                .depositNumber("STK-20261214-777111")
                .build();

        BusinessException blocked = assertThrows(BusinessException.class,
                () -> accountLedgerService.internalOpenAndFundSaving(openKey, delayedOpen));
        assertEquals("SAGA_ALREADY_COMPENSATED", blocked.getErrorCode());
        assertEquals(0, new BigDecimal("5000000.0000").compareTo(accountStore.get(5L).getBalance()),
                "Delayed open packet must never debit customer funds after timeout tombstone");
    }
}

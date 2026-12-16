package com.minibanking.saving.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtClaims;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.saving.dto.SavingDtos.*;
import com.minibanking.saving.entity.SavingDeposit;
import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.repository.SavingDepositRepository;
import com.minibanking.saving.repository.SavingProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class SavingSagaResilienceTest {

    private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CUSTOMER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final String INTERNAL_SECRET = "TestInternalSecret";

    private ObjectMapper objectMapper;
    private SavingProductRepository productRepo;
    private SavingDepositRepository depositRepo;
    private JwtUtil jwtUtil;
    private AuditClient auditClient;
    private MockRestServiceServer mockLedgerServer;
    private SavingService savingService;

    private final Map<UUID, SavingDeposit> depositStore = new ConcurrentHashMap<>();
    private final AtomicBoolean failActiveSaveInDb = new AtomicBoolean(false);

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().findAndAddModules().build();
        depositStore.clear();
        failActiveSaveInDb.set(false);

        SecurityContext.set(UserPrincipal.builder()
                .userId(USER_ID)
                .customerId(CUSTOMER_ID)
                .username("customer1")
                .role(Role.CUSTOMER)
                .build(), "127.0.0.1");

        SavingProduct product6M = SavingProduct.builder()
                .id(1L)
                .name("Tiết kiệm 6 Tháng")
                .termMonths(6)
                .annualInterestRate(new BigDecimal("0.055000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .minAmount(new BigDecimal("10000.0000"))
                .maxAmount(new BigDecimal("5000000000.0000"))
                .multipleAmount(new BigDecimal("100.0000"))
                .active(true)
                .build();

        productRepo = mock(SavingProductRepository.class);
        when(productRepo.findById(1L)).thenReturn(Optional.of(product6M));

        depositRepo = mock(SavingDepositRepository.class);
        when(depositRepo.existsByDepositNumber(anyString())).thenAnswer(inv ->
                depositStore.values().stream().anyMatch(d -> d.getDepositNumber().equals(inv.getArgument(0))));
        when(depositRepo.findByOpenIdempotencyKey(anyString())).thenAnswer(inv ->
                depositStore.values().stream()
                        .filter(d -> inv.getArgument(0).equals(d.getOpenIdempotencyKey()))
                        .findFirst());
        when(depositRepo.findById(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(depositStore.get(inv.<UUID>getArgument(0))).map(SavingSagaResilienceTest::copyDeposit));
        when(depositRepo.findByIdForUpdate(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(depositStore.get(inv.<UUID>getArgument(0))).map(SavingSagaResilienceTest::copyDeposit));
        when(depositRepo.findByUserIdAndStatusInOrderByCreatedAtDesc(any(UUID.class), anyCollection())).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            Collection<String> statuses = inv.getArgument(1);
            return depositStore.values().stream()
                    .filter(d -> uid.equals(d.getUserId()) && statuses.contains(d.getStatus()))
                    .toList();
        });
        when(depositRepo.findStuckSagas(any(Instant.class))).thenAnswer(inv -> {
            Instant cutoff = inv.getArgument(0);
            return depositStore.values().stream()
                    .filter(d -> "OPEN_COMPENSATING".equals(d.getSagaStatus())
                            || (("OPENING".equals(d.getSagaStatus()) || "SETTLING".equals(d.getSagaStatus()))
                            && (d.getUpdatedAt() == null || d.getUpdatedAt().isBefore(cutoff))))
                    .toList();
        });

        AnswerSave saveAnswer = new AnswerSave();
        when(depositRepo.save(any(SavingDeposit.class))).thenAnswer(saveAnswer::apply);
        when(depositRepo.saveAndFlush(any(SavingDeposit.class))).thenAnswer(saveAnswer::apply);

        jwtUtil = new JwtUtil("TestSecretKeyForUnitTesting2026SecureLab!");
        auditClient = new AuditClient("http://localhost:8085", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {
                // no-op in unit tests
            }
        };

        PlatformTransactionManager noOpTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8083");
        mockLedgerServer = MockRestServiceServer.bindTo(builder).build();

        savingService = new SavingService(
                productRepo,
                depositRepo,
                jwtUtil,
                auditClient,
                objectMapper,
                noOpTxManager,
                null,
                builder.build(),
                INTERNAL_SECRET
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    private class AnswerSave {
        SavingDeposit apply(org.mockito.invocation.InvocationOnMock inv) {
            SavingDeposit d = inv.getArgument(0);
            if (failActiveSaveInDb.get() && "ACTIVE".equals(d.getStatus()) && d.getSavingAccountId() != null) {
                throw new DataAccessResourceFailureException("Simulated PostgreSQL connection loss after ledger open");
            }
            if (d.getId() == null) {
                d.setId(UUID.randomUUID());
                d.prePersist();
            } else {
                d.preUpdate();
            }
            depositStore.put(d.getId(), copyDeposit(d));
            return d;
        }
    }

    private static SavingDeposit copyDeposit(SavingDeposit src) {
        return SavingDeposit.builder()
                .id(src.getId())
                .depositNumber(src.getDepositNumber())
                .userId(src.getUserId())
                .sourcePaymentAccountId(src.getSourcePaymentAccountId())
                .sourcePaymentAccountNumber(src.getSourcePaymentAccountNumber())
                .savingAccountId(src.getSavingAccountId())
                .savingAccountNumber(src.getSavingAccountNumber())
                .productId(src.getProductId())
                .productName(src.getProductName())
                .termMonths(src.getTermMonths())
                .annualInterestRate(src.getAnnualInterestRate())
                .earlySettlementRate(src.getEarlySettlementRate())
                .principalAmount(src.getPrincipalAmount())
                .expectedInterest(src.getExpectedInterest())
                .settledInterest(src.getSettledInterest())
                .totalSettledAmount(src.getTotalSettledAmount())
                .startDate(src.getStartDate())
                .maturityDate(src.getMaturityDate())
                .status(src.getStatus())
                .sagaStatus(src.getSagaStatus())
                .openTransactionRef(src.getOpenTransactionRef())
                .settleTransactionRef(src.getSettleTransactionRef())
                .openIdempotencyKey(src.getOpenIdempotencyKey())
                .ledgerOpenIdempotencyKey(src.getLedgerOpenIdempotencyKey())
                .ledgerSettleIdempotencyKey(src.getLedgerSettleIdempotencyKey())
                .pendingDestAccountId(src.getPendingDestAccountId())
                .pendingSettleInterest(src.getPendingSettleInterest())
                .failureReason(src.getFailureReason())
                .settledAt(src.getSettledAt())
                .createdAt(src.getCreatedAt())
                .updatedAt(src.getUpdatedAt())
                .build();
    }

    @Test
    void openSaving_whenLedgerTimesOut_immediatelyCompensatesWithExactSameDeterministicKeyAndAllowsRetry() throws Exception {
        OpenSavingRequest req = new OpenSavingRequest();
        req.setSourcePaymentAccountId(5L);
        req.setProductId(1L);
        req.setPrincipalAmount(new BigDecimal("1000000"));

        AtomicReference<String> capturedOpenKey = new AtomicReference<>();
        AtomicReference<String> capturedCompensateKey = new AtomicReference<>();

        // 1. /savings/open times out on socket read
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> capturedOpenKey.set(request.getHeaders().getFirst("Idempotency-Key")))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        // 2. SavingService must immediately invoke /savings/open/compensate with the EXACT same SAVING_OPEN:<uuid> key!
        InternalCompensateOpenLedgerRes compRes = InternalCompensateOpenLedgerRes.builder()
                .outcome("COMPENSATED")
                .refundedAmount(new BigDecimal("1000000.0000"))
                .compensatedAt(Instant.now())
                .build();
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open/compensate"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> capturedCompensateKey.set(request.getHeaders().getFirst("Idempotency-Key")))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(compRes)), MediaType.APPLICATION_JSON));

        BusinessException timeoutEx = assertThrows(BusinessException.class,
                () -> savingService.openSaving("client-idemp-key-1", req));
        assertEquals("LEDGER_TIMEOUT_COMPENSATED", timeoutEx.getErrorCode());
        assertNotNull(capturedOpenKey.get());
        assertTrue(capturedOpenKey.get().startsWith("SAVING_OPEN:"));
        assertEquals(capturedOpenKey.get(), capturedCompensateKey.get(),
                "Compensation must target the exact deterministic SAVING_OPEN:<depositId> key");
        assertTrue(savingService.listDeposits().isEmpty(),
                "Compensated failed Saga records must never leak into customer deposit listing");

        // 3. Client retries with the EXACT SAME client-idemp-key-1 -> succeeds cleanly!
        mockLedgerServer.reset();
        InternalOpenLedgerRes okRes = InternalOpenLedgerRes.builder()
                .savingAccountId(99L)
                .savingAccountNumber("290288888888")
                .sourcePaymentAccountNumber("190200000001")
                .transactionId(UUID.randomUUID())
                .referenceCode("TXN-20261214-111222-333")
                .build();
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(okRes)), MediaType.APPLICATION_JSON));

        SavingDeposit succeeded = savingService.openSaving("client-idemp-key-1", req);
        assertEquals("ACTIVE", succeeded.getStatus());
        assertEquals("290288888888", succeeded.getSavingAccountNumber());
        mockLedgerServer.verify();
    }

    @Test
    void openSaving_whenSavingDbFailsAfterLedgerDebited_immediatelyCompensatesLedgerToPreventStuckFunds() throws Exception {
        OpenSavingRequest req = new OpenSavingRequest();
        req.setSourcePaymentAccountId(5L);
        req.setProductId(1L);
        req.setPrincipalAmount(new BigDecimal("2000000"));

        InternalOpenLedgerRes okRes = InternalOpenLedgerRes.builder()
                .savingAccountId(105L)
                .savingAccountNumber("290299999999")
                .sourcePaymentAccountNumber("190200000001")
                .transactionId(UUID.randomUUID())
                .referenceCode("TXN-20261214-555666-777")
                .build();

        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(okRes)), MediaType.APPLICATION_JSON));

        InternalCompensateOpenLedgerRes compRes = InternalCompensateOpenLedgerRes.builder()
                .outcome("COMPENSATED")
                .savingAccountId(105L)
                .refundedAmount(new BigDecimal("2000000.0000"))
                .compensatedAt(Instant.now())
                .build();
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open/compensate"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(compRes)), MediaType.APPLICATION_JSON));

        // Simulate local DB failure right when SavingService tries to save status=ACTIVE after Core Ledger committed!
        failActiveSaveInDb.set(true);

        BusinessException dbEx = assertThrows(BusinessException.class,
                () -> savingService.openSaving("client-db-fail-key", req));
        assertEquals("SAVING_DB_ERROR_COMPENSATED", dbEx.getErrorCode());
        mockLedgerServer.verify();
    }

    @Test
    void openSaving_whenLedgerCompletelyDownDuringTimeout_backgroundSchedulerRecoversAndCompensatesLater() throws Exception {
        OpenSavingRequest req = new OpenSavingRequest();
        req.setSourcePaymentAccountId(5L);
        req.setProductId(1L);
        req.setPrincipalAmount(new BigDecimal("1500000"));

        // Both /open and inline /open/compensate fail due to network outage
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection reset");
                });
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open/compensate"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection refused");
                });

        BusinessException queuedEx = assertThrows(BusinessException.class,
                () -> savingService.openSaving("client-outage-key", req));
        assertEquals("LEDGER_UNAVAILABLE_COMPENSATION_QUEUED", queuedEx.getErrorCode());

        SavingDeposit stuck = depositStore.values().iterator().next();
        assertEquals(SavingService.SAGA_OPEN_COMPENSATING, stuck.getSagaStatus());

        // Core Ledger comes back online -> background scheduler sweeps and compensates!
        mockLedgerServer.reset();
        InternalCompensateOpenLedgerRes compRes = InternalCompensateOpenLedgerRes.builder()
                .outcome("COMPENSATED")
                .refundedAmount(new BigDecimal("1500000.0000"))
                .compensatedAt(Instant.now())
                .build();
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/open/compensate"))
                .andExpect(header("Idempotency-Key", stuck.resolveLedgerOpenKey()))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(compRes)), MediaType.APPLICATION_JSON));

        int recovered = savingService.recoverStuckSagas(Duration.ofSeconds(15));
        assertEquals(1, recovered);
        assertEquals("FAILED", depositStore.get(stuck.getId()).getStatus());
        assertEquals(SavingService.SAGA_COMPENSATED, depositStore.get(stuck.getId()).getSagaStatus());
        mockLedgerServer.verify();
    }

    @Test
    void settleSaving_whenSettleTimesOutAfterLedgerCommitted_reconcilesCleanlyEvenWithNewIdempotencyKeyAndNewOtpJti() throws Exception {
        UUID depId = UUID.randomUUID();
        SavingDeposit activeDep = SavingDeposit.builder()
                .id(depId)
                .depositNumber("STK-20261214-654321")
                .userId(USER_ID)
                .sourcePaymentAccountId(5L)
                .sourcePaymentAccountNumber("190200000001")
                .savingAccountId(88L)
                .savingAccountNumber("290265432100")
                .productId(1L)
                .productName("Tiết kiệm 6 Tháng")
                .termMonths(6)
                .annualInterestRate(new BigDecimal("0.055000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .principalAmount(new BigDecimal("1000000.0000"))
                .expectedInterest(new BigDecimal("27349.3151"))
                .startDate(java.time.LocalDate.of(2026, 6, 14))
                .maturityDate(java.time.LocalDate.of(2026, 12, 14))
                .status("ACTIVE")
                .sagaStatus(SavingService.SAGA_ACTIVE)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        depositStore.put(depId, activeDep);

        String otpToken1 = jwtUtil.generateStepUpToken(USER_ID, "customer1", Role.CUSTOMER, "SAVING_SETTLE", 300);
        String otpToken2 = jwtUtil.generateStepUpToken(USER_ID, "customer1", Role.CUSTOMER, "SAVING_SETTLE", 300);

        // Attempt 1: /savings/settle times out AND immediate /settle/status check also times out
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/settle"))
                .andExpect(header("Idempotency-Key", "SAVING_SETTLE:" + depId))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out");
                });
        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/settle/status"))
                .andExpect(header("Idempotency-Key", "SAVING_SETTLE:" + depId))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out");
                });

        SettleSavingRequest settleReq = new SettleSavingRequest();
        settleReq.setDestinationPaymentAccountId(5L);
        settleReq.setSimulateMaturity(true);

        BusinessException ex1 = assertThrows(BusinessException.class,
                () -> savingService.settleSaving(depId, "random-ui-key-1", otpToken1, settleReq));
        assertEquals("LEDGER_SETTLE_TIMEOUT", ex1.getErrorCode());
        assertEquals(SavingService.SAGA_SETTLING, depositStore.get(depId).getSagaStatus());

        // Attempt 2: User clicks "Tất toán sổ" again in UI -> sends BRAND NEW client Idempotency-Key & BRAND NEW OTP JTI!
        // Core Ledger actually committed Attempt 1 -> /settle/status returns settled=true and SavingService completes cleanly!
        mockLedgerServer.reset();
        InternalSettleLedgerRes committedRes = InternalSettleLedgerRes.builder()
                .transactionId(UUID.randomUUID())
                .referenceCode("TXN-20261214-999888-777")
                .totalPaidOut(new BigDecimal("1027424.6575"))
                .settledAt(Instant.now())
                .build();
        InternalCheckSettleStatusRes statusRes = InternalCheckSettleStatusRes.builder()
                .settled(true)
                .result(committedRes)
                .build();

        mockLedgerServer.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/settle/status"))
                .andExpect(header("Idempotency-Key", "SAVING_SETTLE:" + depId))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(statusRes)), MediaType.APPLICATION_JSON));

        SavingDeposit settled = savingService.settleSaving(depId, "random-ui-key-2", otpToken2, settleReq);
        assertEquals("SETTLED", settled.getStatus());
        assertEquals(SavingService.SAGA_SETTLED, settled.getSagaStatus());
        assertEquals("TXN-20261214-999888-777", settled.getSettleTransactionRef());
        assertEquals(0, new BigDecimal("1027424.6575").compareTo(settled.getTotalSettledAmount()));
        mockLedgerServer.verify();
    }
}

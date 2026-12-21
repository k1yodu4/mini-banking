package com.minibanking.saving.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SavingValidationAndInterestTest {

    private static final UUID USER1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID USER2_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private ObjectMapper objectMapper;
    private JwtUtil jwtUtil;
    private MockRestServiceServer mockLedger;
    private SavingService savingService;
    private final Map<UUID, SavingDeposit> deposits = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().findAndAddModules().build();
        jwtUtil = new JwtUtil("SavingValidationTestJwtSecretKey2026SecureLab!");
        deposits.clear();

        SecurityContext.set(UserPrincipal.builder()
                .userId(USER1_ID).username("customer1").role(Role.CUSTOMER).build(), "127.0.0.1");

        SavingProduct product = SavingProduct.builder()
                .id(1L)
                .name("Tiết kiệm 6 Tháng")
                .termMonths(6)
                .annualInterestRate(new BigDecimal("0.060000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .minAmount(new BigDecimal("10000.0000"))
                .maxAmount(new BigDecimal("100000000.0000"))
                .multipleAmount(new BigDecimal("100.0000"))
                .active(true)
                .build();

        SavingProductRepository productRepo = mock(SavingProductRepository.class);
        when(productRepo.findById(1L)).thenReturn(Optional.of(product));

        SavingDepositRepository depositRepo = mock(SavingDepositRepository.class);
        when(depositRepo.findByIdForUpdate(any(UUID.class))).thenAnswer(i ->
                Optional.ofNullable(deposits.get(i.<UUID>getArgument(0))));
        when(depositRepo.save(any(SavingDeposit.class))).thenAnswer(i -> {
            SavingDeposit d = i.getArgument(0);
            if (d.getId() == null) d.setId(UUID.randomUUID());
            deposits.put(d.getId(), d);
            return d;
        });
        when(depositRepo.saveAndFlush(any(SavingDeposit.class))).thenAnswer(i -> {
            SavingDeposit d = i.getArgument(0);
            if (d.getId() == null) d.setId(UUID.randomUUID());
            deposits.put(d.getId(), d);
            return d;
        });

        AuditClient noOpAudit = new AuditClient("http://127.0.0.1:0", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {}
        };
        PlatformTransactionManager noOpTx = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }
            @Override public void commit(TransactionStatus status) {}
            @Override public void rollback(TransactionStatus status) {}
        };

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8083");
        mockLedger = MockRestServiceServer.bindTo(builder).build();

        savingService = new SavingService(
                productRepo, depositRepo, jwtUtil, noOpAudit, objectMapper, noOpTx, null, builder.build(), "sec"
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    @Test
    void openSaving_enforcesMinMaxAndMultipleAmountValidationRules() {
        OpenSavingRequest belowMin = new OpenSavingRequest();
        belowMin.setSourcePaymentAccountId(5L);
        belowMin.setProductId(1L);
        belowMin.setPrincipalAmount(new BigDecimal("5000"));
        assertEquals("BELOW_MIN_AMOUNT",
                assertThrows(BusinessException.class, () -> savingService.openSaving("k1", belowMin)).getErrorCode());

        OpenSavingRequest aboveMax = new OpenSavingRequest();
        aboveMax.setSourcePaymentAccountId(5L);
        aboveMax.setProductId(1L);
        aboveMax.setPrincipalAmount(new BigDecimal("200000000"));
        assertEquals("EXCEEDS_MAX_AMOUNT",
                assertThrows(BusinessException.class, () -> savingService.openSaving("k2", aboveMax)).getErrorCode());

        OpenSavingRequest badStep = new OpenSavingRequest();
        badStep.setSourcePaymentAccountId(5L);
        badStep.setProductId(1L);
        badStep.setPrincipalAmount(new BigDecimal("50055"));
        assertEquals("INVALID_AMOUNT_MULTIPLE",
                assertThrows(BusinessException.class, () -> savingService.openSaving("k3", badStep)).getErrorCode());
    }

    @Test
    void settleSaving_calculatesMaturityVsEarlySettlementInterestAccurately() throws Exception {
        LocalDate start = LocalDate.now().minusDays(30);
        LocalDate maturity = start.plusMonths(6);
        long fullTermDays = ChronoUnit.DAYS.between(start, maturity);

        // 1. Early settlement (30 days at 0.5%/year on 10,000,000 VND)
        UUID earlyId = UUID.randomUUID();
        deposits.put(earlyId, SavingDeposit.builder()
                .id(earlyId).depositNumber("STK-EARLY-01").userId(USER1_ID)
                .sourcePaymentAccountId(5L).savingAccountId(50L).savingAccountNumber("29020001")
                .productId(1L).productName("6M").termMonths(6)
                .annualInterestRate(new BigDecimal("0.060000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .principalAmount(new BigDecimal("10000000.0000"))
                .expectedInterest(new BigDecimal("300000.0000"))
                .startDate(start).maturityDate(maturity)
                .status("ACTIVE").sagaStatus("ACTIVE")
                .createdAt(Instant.now()).build());

        BigDecimal expectedEarlyInterest = new BigDecimal("10000000")
                .multiply(new BigDecimal("0.005000"))
                .multiply(BigDecimal.valueOf(30))
                .divide(BigDecimal.valueOf(365), 0, RoundingMode.HALF_UP)
                .setScale(4, RoundingMode.UNNECESSARY);

        AtomicReference<InternalSettleLedgerReq> sentEarlyReq = new AtomicReference<>();
        mockLedger.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/settle"))
                .andExpect(req -> {
                    String jsonBody = ((org.springframework.mock.http.client.MockClientHttpRequest) req)
                            .getBodyAsString(java.nio.charset.StandardCharsets.UTF_8);
                    InternalSettleLedgerReq body = objectMapper.readValue(jsonBody, InternalSettleLedgerReq.class);
                    sentEarlyReq.set(body);
                })
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(
                        InternalSettleLedgerRes.builder()
                                .transactionId(UUID.randomUUID())
                                .referenceCode("TXN-EARLY")
                                .totalPaidOut(new BigDecimal("10000000").add(expectedEarlyInterest))
                                .settledAt(Instant.now()).build()
                )), MediaType.APPLICATION_JSON));

        SettleSavingRequest earlyReq = new SettleSavingRequest();
        earlyReq.setSimulateMaturity(false);
        String otp1 = jwtUtil.generateStepUpToken(USER1_ID, "customer1", Role.CUSTOMER, "SAVING_SETTLE", 180);
        SavingDeposit settledEarly = savingService.settleSaving(earlyId, "k-early", otp1, earlyReq);

        assertEquals(0, expectedEarlyInterest.compareTo(sentEarlyReq.get().getInterestAmount()));
        assertEquals(0, expectedEarlyInterest.compareTo(settledEarly.getSettledInterest()));

        // 2. Full maturity settlement (fullTermDays at 6.0%/year on 10,000,000 VND)
        mockLedger.reset();
        UUID matureId = UUID.randomUUID();
        deposits.put(matureId, SavingDeposit.builder()
                .id(matureId).depositNumber("STK-MATURE-01").userId(USER1_ID)
                .sourcePaymentAccountId(5L).savingAccountId(51L).savingAccountNumber("29020002")
                .productId(1L).productName("6M").termMonths(6)
                .annualInterestRate(new BigDecimal("0.060000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .principalAmount(new BigDecimal("10000000.0000"))
                .expectedInterest(new BigDecimal("300000.0000"))
                .startDate(start).maturityDate(maturity)
                .status("ACTIVE").sagaStatus("ACTIVE")
                .createdAt(Instant.now()).build());

        BigDecimal expectedMatureInterest = new BigDecimal("10000000")
                .multiply(new BigDecimal("0.060000"))
                .multiply(BigDecimal.valueOf(fullTermDays))
                .divide(BigDecimal.valueOf(365), 0, RoundingMode.HALF_UP)
                .setScale(4, RoundingMode.UNNECESSARY);

        mockLedger.expect(requestTo("http://localhost:8083/api/v1/internal/ledger/savings/settle"))
                .andRespond(withSuccess(objectMapper.writeValueAsString(ApiResponse.ok(
                        InternalSettleLedgerRes.builder()
                                .transactionId(UUID.randomUUID())
                                .referenceCode("TXN-MATURE")
                                .totalPaidOut(new BigDecimal("10000000").add(expectedMatureInterest))
                                .settledAt(Instant.now()).build()
                )), MediaType.APPLICATION_JSON));

        SettleSavingRequest matureReq = new SettleSavingRequest();
        matureReq.setSimulateMaturity(true);
        String otp2 = jwtUtil.generateStepUpToken(USER1_ID, "customer1", Role.CUSTOMER, "SAVING_SETTLE", 180);
        SavingDeposit settledMature = savingService.settleSaving(matureId, "k-mature", otp2, matureReq);

        assertEquals(0, expectedMatureInterest.compareTo(settledMature.getSettledInterest()));
    }

    @Test
    void settleSaving_blocksIdorWhenCustomerTriesToSettleAnotherUsersDeposit() {
        UUID user2DepId = UUID.randomUUID();
        deposits.put(user2DepId, SavingDeposit.builder()
                .id(user2DepId).depositNumber("STK-USER2").userId(USER2_ID)
                .sourcePaymentAccountId(9L).savingAccountId(60L).savingAccountNumber("29020099")
                .productId(1L).productName("6M").termMonths(6)
                .annualInterestRate(new BigDecimal("0.060000"))
                .earlySettlementRate(new BigDecimal("0.005000"))
                .principalAmount(new BigDecimal("1000000.0000"))
                .expectedInterest(new BigDecimal("30000.0000"))
                .startDate(LocalDate.now()).maturityDate(LocalDate.now().plusMonths(6))
                .status("ACTIVE").sagaStatus("ACTIVE")
                .createdAt(Instant.now()).build());

        String otp = jwtUtil.generateStepUpToken(USER1_ID, "customer1", Role.CUSTOMER, "SAVING_SETTLE", 180);
        BusinessException idorEx = assertThrows(BusinessException.class, () ->
                savingService.settleSaving(user2DepId, "k-idor", otp, new SettleSavingRequest()));
        assertEquals(403, idorEx.getHttpStatus());
    }
}

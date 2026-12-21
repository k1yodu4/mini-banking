package com.minibanking.saving.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtClaims;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.saving.config.SavingDataInitializer;
import com.minibanking.saving.dto.SavingDtos.*;
import com.minibanking.saving.entity.SavingDeposit;
import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.repository.SavingDepositRepository;
import com.minibanking.saving.repository.SavingProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class SavingService {

    private static final Logger log = LoggerFactory.getLogger(SavingService.class);
    private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);
    private static final DecimalFormat MONEY_FMT = new DecimalFormat("#,##0.##");
    private static final List<String> VISIBLE_DEPOSIT_STATUSES = List.of("ACTIVE", "SETTLED");

    public static final String SAGA_OPENING = "OPENING";
    public static final String SAGA_OPEN_COMPENSATING = "OPEN_COMPENSATING";
    public static final String SAGA_ACTIVE = "ACTIVE";
    public static final String SAGA_SETTLING = "SETTLING";
    public static final String SAGA_SETTLED = "SETTLED";
    public static final String SAGA_COMPENSATED = "COMPENSATED";
    public static final String SAGA_FAILED = "FAILED";

    private final SavingProductRepository productRepository;
    private final SavingDepositRepository depositRepository;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final JdbcTemplate jdbcTemplate;
    private final RestClient ledgerClient;
    private final String internalSecret;
    private final ConcurrentHashMap<String, ReentrantLock> localStripedLocks = new ConcurrentHashMap<>();

    @Autowired
    public SavingService(SavingProductRepository productRepository,
                         SavingDepositRepository depositRepository,
                         JwtUtil jwtUtil,
                         AuditClient auditClient,
                         ObjectMapper objectMapper,
                         PlatformTransactionManager transactionManager,
                         JdbcTemplate jdbcTemplate,
                         @Value("${app.services.ledger-url:http://localhost:8083}") String ledgerUrl,
                         @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret,
                         @Value("${app.services.ledger-connect-timeout-ms:3000}") int connectTimeoutMs,
                         @Value("${app.services.ledger-read-timeout-ms:5000}") int readTimeoutMs) {
        this(
                productRepository,
                depositRepository,
                jwtUtil,
                auditClient,
                objectMapper,
                transactionManager,
                jdbcTemplate,
                buildTimedRestClient(ledgerUrl, connectTimeoutMs, readTimeoutMs),
                internalSecret
        );
    }

    public SavingService(SavingProductRepository productRepository,
                         SavingDepositRepository depositRepository,
                         JwtUtil jwtUtil,
                         AuditClient auditClient,
                         ObjectMapper objectMapper,
                         PlatformTransactionManager transactionManager,
                         JdbcTemplate jdbcTemplate,
                         RestClient ledgerClient,
                         String internalSecret) {
        this.productRepository = productRepository;
        this.depositRepository = depositRepository;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.ledgerClient = ledgerClient;
        this.internalSecret = internalSecret;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private static RestClient buildTimedRestClient(String ledgerUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(500, connectTimeoutMs)));
        factory.setReadTimeout(Duration.ofMillis(Math.max(500, readTimeoutMs)));
        return RestClient.builder()
                .baseUrl(ledgerUrl)
                .requestFactory(factory)
                .build();
    }

    public List<SavingProduct> listProducts() {
        return productRepository.findByActiveTrueOrderByTermMonthsAsc();
    }

    public List<SavingDeposit> listDeposits() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (principal.isAdmin()) {
            return depositRepository.findByStatusInOrderByCreatedAtDesc(VISIBLE_DEPOSIT_STATUSES);
        }
        return depositRepository.findByUserIdAndStatusInOrderByCreatedAtDesc(
                principal.getUserId(), VISIBLE_DEPOSIT_STATUSES);
    }

    // =========================================================================
    // Distributed Saga 1: Open Saving Deposit (Two-Phase Saga + Compensation)
    // =========================================================================

    public SavingDeposit openSaving(String idempotencyKey, OpenSavingRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu header Idempotency-Key");
        }

        String cleanClientKey = idempotencyKey.trim();
        String scopedKey = principal.getUserId() + ":" + cleanClientKey;

        // Phase 1 (Short Local Tx 1): Persist deterministic OPENING Saga intent BEFORE remote HTTP call
        OpenPrepResult prep = prepareOpenDeposit(principal, scopedKey, req);
        if (prep.alreadyCompleted()) {
            return prep.deposit();
        }

        SavingDeposit deposit = prep.deposit();
        InternalOpenLedgerReq ledgerReq = InternalOpenLedgerReq.builder()
                .userId(deposit.getUserId())
                .customerId(principal.getCustomerId())
                .sourcePaymentAccountId(deposit.getSourcePaymentAccountId())
                .accountName(principal.getUsername())
                .principalAmount(deposit.getPrincipalAmount())
                .annualInterestRate(deposit.getAnnualInterestRate())
                .termMonths(deposit.getTermMonths())
                .depositNumber(deposit.getDepositNumber())
                .build();

        // Phase 2 (No DB connection held!): Call Core Ledger with deterministic Saga key
        InternalOpenLedgerRes ledgerRes;
        try {
            ledgerRes = callLedger(
                    "/api/v1/internal/ledger/savings/open",
                    deposit.resolveLedgerOpenKey(),
                    ledgerReq,
                    new TypeReference<ApiResponse<InternalOpenLedgerRes>>() {}
            );
        } catch (LedgerAmbiguousException ambEx) {
            // Timeout / Network failure / 5xx: Outcome on Core Ledger is unknown -> Compensate immediately!
            return handleAmbiguousOpenFailure(deposit, ambEx);
        } catch (BusinessException be) {
            if ("SAGA_ALREADY_COMPENSATED".equals(be.getErrorCode())) {
                markOpenSagaFailed(deposit.getId(), SAGA_COMPENSATED, be.getMessage());
                throw new BusinessException("LEDGER_TIMEOUT_COMPENSATED", 503,
                        "Giao dịch trước đó quá thời gian chờ và đã được hệ thống hoàn trả số dư an toàn. Vui lòng thử lại.");
            }
            // Definite 4xx business rejection from Core Ledger (no money debited)
            markOpenSagaFailed(deposit.getId(), SAGA_FAILED, be.getMessage());
            throw be;
        }

        // Phase 3 (Short Local Tx 2): Finalize deposit as ACTIVE; if local DB fails, trigger immediate compensation!
        FinalizeOpenOutcome outcome;
        try {
            outcome = finalizeOpenSuccessWithRetry(deposit.getId(), ledgerRes);
        } catch (Exception dbEx) {
            log.error("CRITICAL: Saving DB failed after Core Ledger debited funds for deposit {}. Triggering immediate Saga compensation!",
                    deposit.getDepositNumber(), dbEx);
            compensateOpenSaga(deposit, "Saving DB failure after ledger open: " + dbEx.getMessage());
            throw new BusinessException("SAVING_DB_ERROR_COMPENSATED", 503,
                    "Lỗi cơ sở dữ liệu khi ghi nhận sổ tiết kiệm. Hệ thống đã tự động hoàn trả số dư về tài khoản thanh toán.");
        }

        if (outcome.alreadyCompensating()) {
            compensateOpenSaga(deposit, "Concurrent timeout triggered compensation before finalization");
            throw new BusinessException("LEDGER_TIMEOUT_COMPENSATED", 503,
                    "Giao dịch quá thời gian chờ và đã được hệ thống hoàn trả số dư an toàn. Vui lòng thử lại.");
        }

        SavingDeposit finalized = outcome.deposit();
        if (outcome.transitioned()) {
            auditClient.logAction("SAVING_OPENED", "SAVING_DEPOSIT", finalized.getDepositNumber(),
                    null, finalized,
                    "Mở sổ tiết kiệm " + finalized.getDepositNumber() + " số tiền "
                            + MONEY_FMT.format(finalized.getPrincipalAmount()) + " VND");
        }
        return finalized;
    }

    private OpenPrepResult prepareOpenDeposit(UserPrincipal principal, String scopedKey, OpenSavingRequest req) {
        ReentrantLock jvmLock = jdbcTemplate == null
                ? localStripedLocks.computeIfAbsent("OPEN|" + scopedKey, k -> new ReentrantLock())
                : null;
        if (jvmLock != null) {
            jvmLock.lock();
        }
        try {
            return Objects.requireNonNull(txTemplate.execute(status -> {
                acquireScopedAdvisoryLock(principal.getUserId().toString(), scopedKey);

                SavingProduct product = productRepository.findById(req.getProductId())
                        .filter(SavingProduct::isActive)
                        .orElseThrow(() -> BusinessException.notFound("Không tìm thấy gói kỳ hạn tiết kiệm"));

                validateDepositAmount(req.getPrincipalAmount(), product);
                BigDecimal principalAmount = req.getPrincipalAmount().setScale(4, RoundingMode.HALF_UP);

                Optional<SavingDeposit> existingOpt = depositRepository.findByOpenIdempotencyKey(scopedKey);
                if (existingOpt.isPresent()) {
                    SavingDeposit existing = existingOpt.get();
                    if (!Objects.equals(existing.getProductId(), req.getProductId())
                            || !Objects.equals(existing.getSourcePaymentAccountId(), req.getSourcePaymentAccountId())
                            || existing.getPrincipalAmount().compareTo(principalAmount) != 0) {
                        throw BusinessException.conflict("IDEMPOTENCY_KEY_CONFLICT",
                                "Idempotency-Key này đã được sử dụng cho một yêu cầu mở sổ tiết kiệm có nội dung khác");
                    }
                    if ("ACTIVE".equals(existing.getStatus()) || "SETTLED".equals(existing.getStatus())) {
                        return new OpenPrepResult(existing, true);
                    }
                    if (SAGA_OPEN_COMPENSATING.equals(existing.getSagaStatus())) {
                        throw BusinessException.conflict("SAGA_COMPENSATING",
                                "Giao dịch trước đó gặp sự cố kết nối và đang được hoàn trả tự động. Vui lòng thử lại sau giây lát.");
                    }
                    return new OpenPrepResult(existing, false);
                }

                LocalDate startDate = LocalDate.now();
                LocalDate maturityDate = startDate.plusMonths(product.getTermMonths());
                long termDays = ChronoUnit.DAYS.between(startDate, maturityDate);
                BigDecimal expectedInterest = calculateInterest(principalAmount, product.getAnnualInterestRate(), termDays);
                String depositNumber = generateUniqueDepositNumber(startDate);

                SavingDeposit draft = SavingDeposit.builder()
                        .depositNumber(depositNumber)
                        .userId(principal.getUserId())
                        .sourcePaymentAccountId(req.getSourcePaymentAccountId())
                        .productId(product.getId())
                        .productName(product.getName())
                        .termMonths(product.getTermMonths())
                        .annualInterestRate(product.getAnnualInterestRate())
                        .earlySettlementRate(product.getEarlySettlementRate())
                        .principalAmount(principalAmount)
                        .expectedInterest(expectedInterest)
                        .startDate(startDate)
                        .maturityDate(maturityDate)
                        .status(SAGA_OPENING)
                        .sagaStatus(SAGA_OPENING)
                        .openIdempotencyKey(scopedKey)
                        .build();
                draft = depositRepository.save(draft);
                draft.setLedgerOpenIdempotencyKey("SAVING_OPEN:" + draft.getId());
                draft = depositRepository.saveAndFlush(draft);

                return new OpenPrepResult(draft, false);
            }));
        } finally {
            if (jvmLock != null) {
                jvmLock.unlock();
            }
        }
    }

    private FinalizeOpenOutcome finalizeOpenSuccessWithRetry(UUID depositId, InternalOpenLedgerRes ledgerRes) {
        RuntimeException lastError = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return Objects.requireNonNull(txTemplate.execute(status -> {
                    SavingDeposit locked = depositRepository.findByIdForUpdate(depositId)
                            .orElseThrow(() -> new IllegalStateException("Missing saving deposit " + depositId));

                    if ("ACTIVE".equals(locked.getStatus()) || "SETTLED".equals(locked.getStatus())) {
                        return new FinalizeOpenOutcome(locked, false, false);
                    }
                    if (SAGA_OPEN_COMPENSATING.equals(locked.getSagaStatus())
                            || SAGA_COMPENSATED.equals(locked.getSagaStatus())
                            || "FAILED".equals(locked.getStatus())) {
                        return new FinalizeOpenOutcome(locked, false, true);
                    }

                    locked.setSavingAccountId(ledgerRes.getSavingAccountId());
                    locked.setSavingAccountNumber(ledgerRes.getSavingAccountNumber());
                    locked.setSourcePaymentAccountNumber(ledgerRes.getSourcePaymentAccountNumber());
                    locked.setOpenTransactionRef(ledgerRes.getReferenceCode());
                    locked.setStatus("ACTIVE");
                    locked.setSagaStatus(SAGA_ACTIVE);
                    locked.setFailureReason(null);
                    locked = depositRepository.saveAndFlush(locked);
                    return new FinalizeOpenOutcome(locked, true, false);
                }));
            } catch (RuntimeException ex) {
                lastError = ex;
                if (attempt == 1) {
                    sleepQuietly(150);
                }
            }
        }
        throw lastError;
    }

    private SavingDeposit handleAmbiguousOpenFailure(SavingDeposit deposit, LedgerAmbiguousException ambEx) {
        // Atomically transition OPENING -> OPEN_COMPENSATING unless a concurrent retry already marked it ACTIVE
        try {
            SavingDeposit current = txTemplate.execute(status -> {
                SavingDeposit locked = depositRepository.findByIdForUpdate(deposit.getId()).orElse(null);
                if (locked == null) {
                    return null;
                }
                if ("ACTIVE".equals(locked.getStatus()) || "SETTLED".equals(locked.getStatus())) {
                    return locked;
                }
                locked.setSagaStatus(SAGA_OPEN_COMPENSATING);
                locked.setFailureReason(truncateReason(ambEx.getMessage()));
                return depositRepository.saveAndFlush(locked);
            });
            if (current != null && ("ACTIVE".equals(current.getStatus()) || "SETTLED".equals(current.getStatus()))) {
                return current;
            }
        } catch (Exception dbEx) {
            log.warn("Could not persist OPEN_COMPENSATING marker for {} (will still attempt ledger compensation): {}",
                    deposit.getDepositNumber(), dbEx.getMessage());
        }

        boolean compensated = compensateOpenSaga(deposit, ambEx.getMessage());
        if (compensated) {
            throw new BusinessException("LEDGER_TIMEOUT_COMPENSATED", 503,
                    "Kết nối tới Core Ledger bị gián đoạn; hệ thống đã tự động kiểm tra và hoàn trả số dư an toàn. Vui lòng thử lại.");
        }
        throw new BusinessException("LEDGER_UNAVAILABLE_COMPENSATION_QUEUED", 503,
                "Không thể kết nối tới Core Ledger Service; giao dịch đã được đưa vào tiến trình tự động đối soát và hoàn trả số dư.");
    }

    public boolean compensateOpenSaga(SavingDeposit deposit, String reason) {
        InternalCompensateOpenLedgerReq compReq = InternalCompensateOpenLedgerReq.builder()
                .userId(deposit.getUserId())
                .depositNumber(deposit.getDepositNumber())
                .reason(truncateReason(reason))
                .build();
        try {
            InternalCompensateOpenLedgerRes compRes = callLedger(
                    "/api/v1/internal/ledger/savings/open/compensate",
                    deposit.resolveLedgerOpenKey(),
                    compReq,
                    new TypeReference<ApiResponse<InternalCompensateOpenLedgerRes>>() {}
            );
            markOpenSagaFailed(deposit.getId(), SAGA_COMPENSATED,
                    "Outcome=" + compRes.getOutcome() + " | " + truncateReason(reason));
            return true;
        } catch (Exception ex) {
            log.error("Saga compensation attempt failed for deposit {} (key={}), background scheduler will retry: {}",
                    deposit.getDepositNumber(), deposit.resolveLedgerOpenKey(), ex.getMessage());
            return false;
        }
    }

    private void markOpenSagaFailed(UUID depositId, String finalSagaStatus, String reason) {
        try {
            txTemplate.executeWithoutResult(status -> {
                depositRepository.findByIdForUpdate(depositId).ifPresent(locked -> {
                    if ("ACTIVE".equals(locked.getStatus()) || "SETTLED".equals(locked.getStatus())) {
                        return;
                    }
                    locked.setStatus("FAILED");
                    locked.setSagaStatus(finalSagaStatus);
                    locked.setFailureReason(truncateReason(reason));
                    // Release client Idempotency-Key after full rollback/compensation so legitimate retries succeed cleanly
                    if (locked.getOpenIdempotencyKey() != null && !locked.getOpenIdempotencyKey().contains(":RELEASED:")) {
                        String released = locked.getOpenIdempotencyKey() + ":RELEASED:" + locked.getId();
                        locked.setOpenIdempotencyKey(released.length() > 160 ? released.substring(0, 160) : released);
                    }
                    depositRepository.saveAndFlush(locked);
                });
            });
        } catch (Exception dbEx) {
            log.warn("Failed to update local FAILED/COMPENSATED state for deposit {} (scheduler will reconcile): {}",
                    depositId, dbEx.getMessage());
        }
    }

    // =========================================================================
    // Distributed Saga 2: Settle Saving Deposit (Deterministic Key + Roll-Forward / Reset)
    // =========================================================================

    public SavingDeposit settleSaving(UUID depositId,
                                      String idempotencyKey,
                                      String stepUpToken,
                                      SettleSavingRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu header Idempotency-Key");
        }

        // FR-04 & Issue 10: Verify Step-Up OTP token and extract unique JTI for one-time consumption
        JwtClaims otpClaims = jwtUtil.verifyStepUpToken(stepUpToken, principal.getUserId(), "SAVING_SETTLE");

        // Phase 1 (Short Local Tx 1): Lock row and freeze deterministic SETTLING parameters
        SettlePrepResult prep = Objects.requireNonNull(txTemplate.execute(status -> {
            SavingDeposit locked = depositRepository.findByIdForUpdate(depositId)
                    .orElseThrow(() -> BusinessException.notFound("Không tìm thấy sổ tiết kiệm"));

            if (!principal.isAdmin() && !principal.getUserId().equals(locked.getUserId())) {
                throw BusinessException.forbidden("Bạn không có quyền tất toán sổ tiết kiệm của người khác");
            }

            if ("SETTLED".equals(locked.getStatus())) {
                return new SettlePrepResult(locked, true, false, null, null);
            }
            if (!"ACTIVE".equals(locked.getStatus())) {
                throw BusinessException.badRequest("INVALID_DEPOSIT_STATUS",
                        "Sổ tiết kiệm không ở trạng thái hoạt động (Trạng thái hiện tại: " + locked.getStatus() + ")");
            }

            BigDecimal requestedInterest = computeSettlementInterest(locked, req);
            Long requestedDestId = (req != null && req.getDestinationPaymentAccountId() != null)
                    ? req.getDestinationPaymentAccountId()
                    : locked.getSourcePaymentAccountId();

            boolean wasAlreadySettling = SAGA_SETTLING.equals(locked.getSagaStatus());
            if (!wasAlreadySettling) {
                locked.setSagaStatus(SAGA_SETTLING);
                locked.setLedgerSettleIdempotencyKey("SAVING_SETTLE:" + locked.getId());
                locked.setPendingDestAccountId(requestedDestId);
                locked.setPendingSettleInterest(requestedInterest);
                locked.setFailureReason(null);
                locked = depositRepository.saveAndFlush(locked);
            }
            return new SettlePrepResult(locked, false, wasAlreadySettling, requestedDestId, requestedInterest);
        }));

        if (prep.alreadySettled()) {
            return prep.deposit();
        }

        SavingDeposit deposit = prep.deposit();

        // If a previous settle attempt was interrupted, first check whether Core Ledger already committed it!
        if (prep.wasAlreadySettling()) {
            InternalCheckSettleStatusRes priorStatus = checkLedgerSettleStatus(deposit);
            if (priorStatus.isSettled() && priorStatus.getResult() != null) {
                return completeSettleAndAudit(deposit.getId(), priorStatus.getResult());
            }
            // Prior attempt never committed on Core Ledger -> safely refresh frozen parameters for current request
            deposit = Objects.requireNonNull(txTemplate.execute(status -> {
                SavingDeposit locked = depositRepository.findByIdForUpdate(depositId).orElseThrow();
                if ("SETTLED".equals(locked.getStatus())) {
                    return locked;
                }
                locked.setSagaStatus(SAGA_SETTLING);
                locked.setLedgerSettleIdempotencyKey("SAVING_SETTLE:" + locked.getId());
                locked.setPendingDestAccountId(prep.requestedDestId());
                locked.setPendingSettleInterest(prep.requestedInterest());
                locked.setFailureReason(null);
                return depositRepository.saveAndFlush(locked);
            }));
            if ("SETTLED".equals(deposit.getStatus())) {
                return deposit;
            }
        }

        Long destPaymentId = deposit.getPendingDestAccountId() != null
                ? deposit.getPendingDestAccountId()
                : prep.requestedDestId();
        BigDecimal interest = deposit.getPendingSettleInterest() != null
                ? deposit.getPendingSettleInterest()
                : prep.requestedInterest();

        InternalSettleLedgerReq ledgerReq = InternalSettleLedgerReq.builder()
                .userId(deposit.getUserId())
                .savingAccountId(deposit.getSavingAccountId())
                .destinationPaymentAccountId(destPaymentId)
                .principalAmount(deposit.getPrincipalAmount())
                .interestAmount(interest)
                .depositNumber(deposit.getDepositNumber())
                .stepUpJti(otpClaims.getJti())
                .build();

        // Phase 2 (No DB connection held!): Call Core Ledger with deterministic settle key
        InternalSettleLedgerRes ledgerRes;
        try {
            ledgerRes = callLedger(
                    "/api/v1/internal/ledger/savings/settle",
                    deposit.resolveLedgerSettleKey(),
                    ledgerReq,
                    new TypeReference<ApiResponse<InternalSettleLedgerRes>>() {}
            );
        } catch (LedgerAmbiguousException ambEx) {
            return handleAmbiguousSettleFailure(deposit, ambEx);
        } catch (BusinessException be) {
            // Definite 4xx rejection from Core Ledger (saving account remains ACTIVE with full balance)
            resetSettleSagaToActive(deposit.getId(), be.getMessage());
            throw be;
        }

        // Phase 3 (Short Local Tx 2): Mark deposit SETTLED
        try {
            return completeSettleAndAudit(deposit.getId(), ledgerRes);
        } catch (Exception dbEx) {
            log.error("Saving DB failed after Core Ledger settled deposit {}. Background scheduler will complete SETTLED state.",
                    deposit.getDepositNumber(), dbEx);
            throw new BusinessException("SAVING_SETTLE_SYNC_PENDING", 503,
                    "Tài khoản tiết kiệm đã được tất toán trên sổ cái; trạng thái sổ đang được đồng bộ tự động.");
        }
    }

    private SavingDeposit handleAmbiguousSettleFailure(SavingDeposit deposit, LedgerAmbiguousException ambEx) {
        try {
            InternalCheckSettleStatusRes check = checkLedgerSettleStatus(deposit);
            if (check.isSettled() && check.getResult() != null) {
                return completeSettleAndAudit(deposit.getId(), check.getResult());
            }
            resetSettleSagaToActive(deposit.getId(), ambEx.getMessage());
            throw new BusinessException("LEDGER_UNAVAILABLE", 503,
                    "Không thể kết nối tới Core Ledger Service (Sổ tiết kiệm vẫn giữ nguyên trạng thái an toàn): "
                            + ambEx.getMessage());
        } catch (BusinessException be) {
            throw be;
        } catch (Exception statusEx) {
            log.warn("Immediate settle status check failed for {} (leaving in SETTLING for background reconciliation): {}",
                    deposit.getDepositNumber(), statusEx.getMessage());
            throw new BusinessException("LEDGER_SETTLE_TIMEOUT", 503,
                    "Kết nối tới Core Ledger bị gián đoạn trong khi tất toán; hệ thống đang tự động đối soát trạng thái sổ.");
        }
    }

    private SavingDeposit completeSettleAndAudit(UUID depositId, InternalSettleLedgerRes ledgerRes) {
        FinalizeSettleOutcome outcome = finalizeSettleSuccessWithRetry(depositId, ledgerRes);
        SavingDeposit settled = outcome.deposit();
        if (outcome.transitioned()) {
            auditClient.logAction("SAVING_SETTLED", "SAVING_DEPOSIT", settled.getDepositNumber(),
                    null, settled,
                    "Tất toán sổ tiết kiệm " + settled.getDepositNumber() + " (Gốc + Lãi = "
                            + MONEY_FMT.format(settled.getTotalSettledAmount()) + " VND)");
        }
        return settled;
    }

    private FinalizeSettleOutcome finalizeSettleSuccessWithRetry(UUID depositId, InternalSettleLedgerRes ledgerRes) {
        RuntimeException lastError = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return Objects.requireNonNull(txTemplate.execute(status -> {
                    SavingDeposit locked = depositRepository.findByIdForUpdate(depositId)
                            .orElseThrow(() -> new IllegalStateException("Missing saving deposit " + depositId));
                    if ("SETTLED".equals(locked.getStatus())) {
                        return new FinalizeSettleOutcome(locked, false);
                    }
                    BigDecimal paidOut = ledgerRes.getTotalPaidOut().setScale(4, RoundingMode.HALF_UP);
                    BigDecimal settledInt = locked.getPendingSettleInterest() != null
                            ? locked.getPendingSettleInterest()
                            : paidOut.subtract(locked.getPrincipalAmount()).max(BigDecimal.ZERO).setScale(4, RoundingMode.HALF_UP);

                    locked.setStatus("SETTLED");
                    locked.setSagaStatus(SAGA_SETTLED);
                    locked.setSettledInterest(settledInt);
                    locked.setTotalSettledAmount(paidOut);
                    locked.setSettleTransactionRef(ledgerRes.getReferenceCode());
                    locked.setSettledAt(ledgerRes.getSettledAt() != null ? ledgerRes.getSettledAt() : Instant.now());
                    locked.setPendingDestAccountId(null);
                    locked.setPendingSettleInterest(null);
                    locked.setFailureReason(null);
                    locked = depositRepository.saveAndFlush(locked);
                    return new FinalizeSettleOutcome(locked, true);
                }));
            } catch (RuntimeException ex) {
                lastError = ex;
                if (attempt == 1) {
                    sleepQuietly(150);
                }
            }
        }
        throw lastError;
    }

    private void resetSettleSagaToActive(UUID depositId, String reason) {
        try {
            txTemplate.executeWithoutResult(status -> {
                depositRepository.findByIdForUpdate(depositId).ifPresent(locked -> {
                    if ("SETTLED".equals(locked.getStatus())) {
                        return;
                    }
                    locked.setSagaStatus(SAGA_ACTIVE);
                    locked.setPendingDestAccountId(null);
                    locked.setPendingSettleInterest(null);
                    locked.setFailureReason(truncateReason(reason));
                    depositRepository.saveAndFlush(locked);
                });
            });
        } catch (Exception dbEx) {
            log.warn("Could not reset SETTLING state to ACTIVE for deposit {}: {}", depositId, dbEx.getMessage());
        }
    }

    private InternalCheckSettleStatusRes checkLedgerSettleStatus(SavingDeposit deposit) {
        InternalCheckSettleStatusReq req = InternalCheckSettleStatusReq.builder()
                .userId(deposit.getUserId())
                .savingAccountId(deposit.getSavingAccountId())
                .build();
        return callLedger(
                "/api/v1/internal/ledger/savings/settle/status",
                deposit.resolveLedgerSettleKey(),
                req,
                new TypeReference<ApiResponse<InternalCheckSettleStatusRes>>() {}
        );
    }

    // =========================================================================
    // Automated Background Saga Reconciliation (Invoked by SavingSagaRecoveryScheduler)
    // =========================================================================

    public int recoverStuckSagas(Duration graceWindow) {
        Instant cutoff = Instant.now().minus(graceWindow != null ? graceWindow : Duration.ofSeconds(15));
        List<SavingDeposit> stuckList = depositRepository.findStuckSagas(cutoff);
        int recoveredCount = 0;

        for (SavingDeposit stuck : stuckList) {
            try {
                String saga = stuck.getSagaStatus();
                if (SAGA_OPENING.equals(saga) || SAGA_OPEN_COMPENSATING.equals(saga)) {
                    if (compensateOpenSaga(stuck, "Background Saga recovery for stuck " + saga + " deposit")) {
                        recoveredCount++;
                        log.info("Saga recovery compensated stuck OPENING deposit {}", stuck.getDepositNumber());
                    }
                } else if (SAGA_SETTLING.equals(saga)) {
                    InternalCheckSettleStatusRes statusRes = checkLedgerSettleStatus(stuck);
                    if (statusRes.isSettled() && statusRes.getResult() != null) {
                        completeSettleAndAudit(stuck.getId(), statusRes.getResult());
                        recoveredCount++;
                        log.info("Saga recovery rolled forward stuck SETTLING deposit {} to SETTLED", stuck.getDepositNumber());
                    } else {
                        resetSettleSagaToActive(stuck.getId(), "Background Saga recovery verified ledger did not settle");
                        recoveredCount++;
                        log.info("Saga recovery reset unexecuted SETTLING deposit {} back to ACTIVE", stuck.getDepositNumber());
                    }
                }
            } catch (Exception ex) {
                log.warn("Background Saga recovery deferred for deposit {} (will retry next cycle): {}",
                        stuck.getDepositNumber(), ex.getMessage());
            }
        }
        return recoveredCount;
    }

    // =========================================================================
    // Validation, Interest Math & HTTP Helpers
    // =========================================================================

    private BigDecimal computeSettlementInterest(SavingDeposit deposit, SettleSavingRequest req) {
        boolean reachedMaturity = !LocalDate.now().isBefore(deposit.getMaturityDate())
                || (req != null && req.isSimulateMaturity());
        if (reachedMaturity) {
            long fullTermDays = ChronoUnit.DAYS.between(deposit.getStartDate(), deposit.getMaturityDate());
            return calculateInterest(deposit.getPrincipalAmount(), deposit.getAnnualInterestRate(), fullTermDays);
        }
        long actualDays = Math.max(0L, ChronoUnit.DAYS.between(deposit.getStartDate(), LocalDate.now()));
        return calculateInterest(deposit.getPrincipalAmount(), deposit.getEarlySettlementRate(), actualDays);
    }

    private String generateUniqueDepositNumber(LocalDate startDate) {
        String prefix = "STK-" + startDate.format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        for (int i = 0; i < 10; i++) {
            String candidate = prefix + ThreadLocalRandom.current().nextInt(100000, 999999);
            if (!depositRepository.existsByDepositNumber(candidate)) {
                return candidate;
            }
        }
        return prefix + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private void acquireScopedAdvisoryLock(String actorId, String scopedKey) {
        if (jdbcTemplate != null) {
            jdbcTemplate.execute((ConnectionCallback<Void>) conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT pg_advisory_xact_lock(hashtext(?), hashtext(?))")) {
                    ps.setString(1, actorId);
                    ps.setString(2, scopedKey);
                    ps.execute();
                }
                return null;
            });
        }
    }

    private void validateDepositAmount(BigDecimal rawAmount, SavingProduct product) {
        if (rawAmount == null || rawAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw BusinessException.badRequest("INVALID_AMOUNT", "Số tiền gửi tiết kiệm phải lớn hơn 0 VND");
        }
        BigDecimal min = product.getMinAmount() != null ? product.getMinAmount() : SavingDataInitializer.DEFAULT_MIN_AMOUNT;
        BigDecimal max = product.getMaxAmount() != null ? product.getMaxAmount() : SavingDataInitializer.DEFAULT_MAX_AMOUNT;
        BigDecimal step = product.getMultipleAmount() != null ? product.getMultipleAmount() : SavingDataInitializer.DEFAULT_MULTIPLE;

        if (rawAmount.compareTo(min) < 0) {
            throw BusinessException.badRequest("BELOW_MIN_AMOUNT",
                    String.format("Số tiền gửi (%s VND) thấp hơn mức tối thiểu quy định là %s VND",
                            MONEY_FMT.format(rawAmount), MONEY_FMT.format(min)));
        }
        if (rawAmount.compareTo(max) > 0) {
            throw BusinessException.badRequest("EXCEEDS_MAX_AMOUNT",
                    String.format("Số tiền gửi (%s VND) vượt quá hạn mức tối đa %s VND/sổ",
                            MONEY_FMT.format(rawAmount), MONEY_FMT.format(max)));
        }
        if (step.compareTo(BigDecimal.ZERO) > 0 && rawAmount.remainder(step).compareTo(BigDecimal.ZERO) != 0) {
            throw BusinessException.badRequest("INVALID_AMOUNT_MULTIPLE",
                    String.format("Số tiền gửi (%s VND) phải là bội số của %s VND",
                            MONEY_FMT.format(rawAmount), MONEY_FMT.format(step)));
        }
    }

    private BigDecimal calculateInterest(BigDecimal principal, BigDecimal annualRate, long days) {
        if (days <= 0 || annualRate.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return principal
                .multiply(annualRate)
                .multiply(BigDecimal.valueOf(days))
                .divide(DAYS_IN_YEAR, 0, RoundingMode.HALF_UP)
                .setScale(4, RoundingMode.UNNECESSARY);
    }

    private <T> T callLedger(String path, String idempotencyKey, Object body, TypeReference<ApiResponse<T>> typeRef) {
        try {
            String rawJson = ledgerClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .header("Idempotency-Key", idempotencyKey)
                    .body(body)
                    .retrieve()
                    .body(String.class);

            ApiResponse<T> parsed = objectMapper.readValue(rawJson, typeRef);
            if (!parsed.isSuccess()) {
                throw BusinessException.badRequest(
                        parsed.getErrorCode() != null ? parsed.getErrorCode() : "LEDGER_ERROR",
                        parsed.getMessage()
                );
            }
            return parsed.getData();
        } catch (HttpStatusCodeException httpEx) {
            int code = httpEx.getStatusCode().value();
            if (code >= 500 || code == 408 || code == 429) {
                throw new LedgerAmbiguousException("LEDGER_HTTP_" + code, code, httpEx.getMessage(), httpEx);
            }
            try {
                ApiResponse<?> err = objectMapper.readValue(httpEx.getResponseBodyAsString(), ApiResponse.class);
                throw new BusinessException(
                        err.getErrorCode() != null ? err.getErrorCode() : "LEDGER_REJECTED",
                        code,
                        err.getMessage() != null ? err.getMessage() : httpEx.getMessage()
                );
            } catch (BusinessException be) {
                throw be;
            } catch (Exception ignored) {
                throw new BusinessException("LEDGER_ERROR", code, httpEx.getMessage());
            }
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            throw new LedgerAmbiguousException("LEDGER_UNAVAILABLE", 503,
                    "Không thể kết nối tới Core Ledger Service: " + e.getMessage(), e);
        }
    }

    private static String truncateReason(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() > 290 ? msg.substring(0, 290) : msg;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private record OpenPrepResult(SavingDeposit deposit, boolean alreadyCompleted) {}

    private record FinalizeOpenOutcome(SavingDeposit deposit, boolean transitioned, boolean alreadyCompensating) {}

    private record SettlePrepResult(SavingDeposit deposit,
                                    boolean alreadySettled,
                                    boolean wasAlreadySettling,
                                    Long requestedDestId,
                                    BigDecimal requestedInterest) {}

    private record FinalizeSettleOutcome(SavingDeposit deposit, boolean transitioned) {}

    static class LedgerAmbiguousException extends RuntimeException {
        private final String errorCode;
        private final int status;

        LedgerAmbiguousException(String errorCode, int status, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
            this.status = status;
        }

        public String getErrorCode() {
            return errorCode;
        }

        public int getStatus() {
            return status;
        }
    }
}

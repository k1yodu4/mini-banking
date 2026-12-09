package com.minibanking.saving.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.saving.dto.SavingDtos.*;
import com.minibanking.saving.entity.SavingDeposit;
import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.repository.SavingDepositRepository;
import com.minibanking.saving.repository.SavingProductRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class SavingService {

    private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);

    private final SavingProductRepository productRepository;
    private final SavingDepositRepository depositRepository;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;
    private final ObjectMapper objectMapper;
    private final RestClient ledgerClient;
    private final String internalSecret;

    public SavingService(SavingProductRepository productRepository,
                         SavingDepositRepository depositRepository,
                         JwtUtil jwtUtil,
                         AuditClient auditClient,
                         ObjectMapper objectMapper,
                         @Value("${app.services.ledger-url:http://localhost:8083}") String ledgerUrl,
                         @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret) {
        this.productRepository = productRepository;
        this.depositRepository = depositRepository;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
        this.objectMapper = objectMapper;
        this.internalSecret = internalSecret;
        this.ledgerClient = RestClient.builder().baseUrl(ledgerUrl).build();
    }

    public List<SavingProduct> listProducts() {
        return productRepository.findByActiveTrueOrderByTermMonthsAsc();
    }

    public List<SavingDeposit> listDeposits() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (principal.isAdmin()) {
            return depositRepository.findAllByOrderByCreatedAtDesc();
        }
        return depositRepository.findByUserIdOrderByCreatedAtDesc(principal.getUserId());
    }

    @Transactional
    public SavingDeposit openSaving(String idempotencyKey, OpenSavingRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu header Idempotency-Key");
        }

        String scopedKey = principal.getUserId() + ":" + idempotencyKey.trim();
        Optional<SavingDeposit> existing = depositRepository.findByOpenIdempotencyKey(scopedKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        SavingProduct product = productRepository.findById(req.getProductId())
                .filter(SavingProduct::isActive)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy gói kỳ hạn tiết kiệm"));

        BigDecimal principalAmount = req.getPrincipalAmount().setScale(4, RoundingMode.HALF_UP);
        if (principalAmount.compareTo(product.getMinAmount()) < 0) {
            throw BusinessException.badRequest("BELOW_MIN_AMOUNT",
                    "Số tiền gửi tối thiểu cho kỳ hạn này là " + product.getMinAmount().stripTrailingZeros().toPlainString() + " VND");
        }

        LocalDate startDate = LocalDate.now();
        LocalDate maturityDate = startDate.plusMonths(product.getTermMonths());
        long termDays = ChronoUnit.DAYS.between(startDate, maturityDate);
        BigDecimal expectedInterest = calculateInterest(principalAmount, product.getAnnualInterestRate(), termDays);

        String depositNumber = "STK-" + startDate.format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + ThreadLocalRandom.current().nextInt(100000, 999999);

        InternalOpenLedgerReq ledgerReq = InternalOpenLedgerReq.builder()
                .userId(principal.getUserId())
                .sourcePaymentAccountId(req.getSourcePaymentAccountId())
                .accountName(principal.getUsername())
                .principalAmount(principalAmount)
                .annualInterestRate(product.getAnnualInterestRate())
                .termMonths(product.getTermMonths())
                .depositNumber(depositNumber)
                .build();

        InternalOpenLedgerRes ledgerRes = callLedger(
                "/api/v1/internal/ledger/savings/open",
                idempotencyKey.trim(),
                ledgerReq,
                new TypeReference<ApiResponse<InternalOpenLedgerRes>>() {}
        );

        SavingDeposit deposit = SavingDeposit.builder()
                .depositNumber(depositNumber)
                .userId(principal.getUserId())
                .sourcePaymentAccountId(req.getSourcePaymentAccountId())
                .sourcePaymentAccountNumber(ledgerRes.getSourcePaymentAccountNumber())
                .savingAccountId(ledgerRes.getSavingAccountId())
                .savingAccountNumber(ledgerRes.getSavingAccountNumber())
                .productId(product.getId())
                .productName(product.getName())
                .termMonths(product.getTermMonths())
                .annualInterestRate(product.getAnnualInterestRate())
                .earlySettlementRate(product.getEarlySettlementRate())
                .principalAmount(principalAmount)
                .expectedInterest(expectedInterest)
                .startDate(startDate)
                .maturityDate(maturityDate)
                .status("ACTIVE")
                .openTransactionRef(ledgerRes.getReferenceCode())
                .openIdempotencyKey(scopedKey)
                .build();
        deposit = depositRepository.save(deposit);

        auditClient.logAction("SAVING_OPENED", "SAVING_DEPOSIT", deposit.getDepositNumber(),
                null, deposit,
                "Mở sổ tiết kiệm " + deposit.getDepositNumber() + " số tiền " + principalAmount + " VND");
        return deposit;
    }

    @Transactional
    public SavingDeposit settleSaving(UUID depositId,
                                      String idempotencyKey,
                                      String stepUpToken,
                                      SettleSavingRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu header Idempotency-Key");
        }

        // FR-04: Enforce 2FA Step-Up OTP verification for savings settlement
        jwtUtil.verifyStepUpToken(stepUpToken, principal.getUserId(), "SAVING_SETTLE");

        SavingDeposit deposit = depositRepository.findById(depositId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy sổ tiết kiệm"));

        // NFR 2.5: Ownership check
        if (!principal.isAdmin() && !principal.getUserId().equals(deposit.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền tất toán sổ tiết kiệm của người khác");
        }

        if ("SETTLED".equals(deposit.getStatus())) {
            return deposit;
        }

        boolean reachedMaturity = !LocalDate.now().isBefore(deposit.getMaturityDate())
                || (req != null && req.isSimulateMaturity());

        BigDecimal interest;
        if (reachedMaturity) {
            long fullTermDays = ChronoUnit.DAYS.between(deposit.getStartDate(), deposit.getMaturityDate());
            interest = calculateInterest(deposit.getPrincipalAmount(), deposit.getAnnualInterestRate(), fullTermDays);
        } else {
            long actualDays = Math.max(0L, ChronoUnit.DAYS.between(deposit.getStartDate(), LocalDate.now()));
            interest = calculateInterest(deposit.getPrincipalAmount(), deposit.getEarlySettlementRate(), actualDays);
        }

        Long destPaymentId = (req != null && req.getDestinationPaymentAccountId() != null)
                ? req.getDestinationPaymentAccountId()
                : deposit.getSourcePaymentAccountId();

        InternalSettleLedgerReq ledgerReq = InternalSettleLedgerReq.builder()
                .userId(deposit.getUserId())
                .savingAccountId(deposit.getSavingAccountId())
                .destinationPaymentAccountId(destPaymentId)
                .principalAmount(deposit.getPrincipalAmount())
                .interestAmount(interest)
                .depositNumber(deposit.getDepositNumber())
                .build();

        InternalSettleLedgerRes ledgerRes = callLedger(
                "/api/v1/internal/ledger/savings/settle",
                idempotencyKey.trim(),
                ledgerReq,
                new TypeReference<ApiResponse<InternalSettleLedgerRes>>() {}
        );

        deposit.setStatus("SETTLED");
        deposit.setSettledInterest(interest);
        deposit.setTotalSettledAmount(ledgerRes.getTotalPaidOut());
        deposit.setSettleTransactionRef(ledgerRes.getReferenceCode());
        deposit.setSettledAt(Instant.now());
        depositRepository.save(deposit);

        auditClient.logAction("SAVING_SETTLED", "SAVING_DEPOSIT", deposit.getDepositNumber(),
                null, deposit,
                "Tất toán sổ tiết kiệm " + deposit.getDepositNumber() + " (Gốc + Lãi = " + ledgerRes.getTotalPaidOut() + " VND)");
        return deposit;
    }

    /**
     * NFR 2.4: Monetary interest calculation using BigDecimal & RoundingMode.HALF_UP (ACT/365).
     */
    private BigDecimal calculateInterest(BigDecimal principal, BigDecimal annualRate, long days) {
        if (days <= 0 || annualRate.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return principal
                .multiply(annualRate)
                .multiply(BigDecimal.valueOf(days))
                .divide(DAYS_IN_YEAR, 4, RoundingMode.HALF_UP);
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
            try {
                ApiResponse<?> err = objectMapper.readValue(httpEx.getResponseBodyAsString(), ApiResponse.class);
                throw new BusinessException(
                        err.getErrorCode() != null ? err.getErrorCode() : "LEDGER_REJECTED",
                        httpEx.getStatusCode().value(),
                        err.getMessage() != null ? err.getMessage() : httpEx.getMessage()
                );
            } catch (BusinessException be) {
                throw be;
            } catch (Exception ignored) {
                throw new BusinessException("LEDGER_ERROR", httpEx.getStatusCode().value(), httpEx.getMessage());
            }
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            throw new BusinessException("LEDGER_UNAVAILABLE", 503,
                    "Không thể kết nối tới Core Ledger Service: " + e.getMessage());
        }
    }
}

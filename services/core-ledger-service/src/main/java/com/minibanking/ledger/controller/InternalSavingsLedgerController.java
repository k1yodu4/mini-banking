package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.service.AccountLedgerService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/internal/ledger")
public class InternalSavingsLedgerController {

    private final AccountLedgerService accountLedgerService;
    private final String internalSecret;

    public InternalSavingsLedgerController(
            AccountLedgerService accountLedgerService,
            @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret) {
        this.accountLedgerService = accountLedgerService;
        this.internalSecret = internalSecret;
    }

    @GetMapping("/accounts/resolve-user")
    public ApiResponse<java.util.UUID> resolveUserByAccountNumber(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestParam(name = "accountNumber") String accountNumber) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalResolveUserIdByAccountNumber(accountNumber));
    }

    @PostMapping("/account-requests/create-initial")
    public ApiResponse<AccountOpeningRequestDto> createInitialAccountRequest(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @Valid @RequestBody InternalInitialAccountRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalCreateInitialRequest(req));
    }

    @PostMapping("/savings/open")
    public ApiResponse<InternalOpenSavingLedgerResponse> openAndFund(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody InternalOpenSavingLedgerRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalOpenAndFundSaving(idempotencyKey, req));
    }

    @PostMapping("/savings/open/compensate")
    public ApiResponse<InternalCompensateOpenSavingResponse> compensateOpen(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestHeader(name = "Idempotency-Key") String openIdempotencyKey,
            @Valid @RequestBody InternalCompensateOpenSavingRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalCompensateOpenSaving(openIdempotencyKey, req));
    }

    @PostMapping("/savings/settle")
    public ApiResponse<InternalSettleSavingLedgerResponse> settle(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody InternalSettleSavingLedgerRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalSettleSaving(idempotencyKey, req));
    }

    @PostMapping("/savings/settle/status")
    public ApiResponse<InternalCheckSettleStatusResponse> checkSettleStatus(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestHeader(name = "Idempotency-Key") String settleIdempotencyKey,
            @Valid @RequestBody InternalCheckSettleStatusRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(accountLedgerService.internalCheckSettleStatus(settleIdempotencyKey, req));
    }

    private void verifySecret(String secret) {
        if (!internalSecret.equals(secret)) {
            throw BusinessException.forbidden("Invalid internal secret");
        }
    }
}

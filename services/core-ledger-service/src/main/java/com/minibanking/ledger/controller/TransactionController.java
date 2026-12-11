package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.ledger.dto.LedgerDtos.InternalTransferRequest;
import com.minibanking.ledger.dto.LedgerDtos.TransactionDetailResponse;
import com.minibanking.ledger.entity.Transaction;
import com.minibanking.ledger.entity.TransactionStatus;
import com.minibanking.ledger.entity.TransactionType;
import com.minibanking.ledger.service.AccountLedgerService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    private final AccountLedgerService accountLedgerService;

    public TransactionController(AccountLedgerService accountLedgerService) {
        this.accountLedgerService = accountLedgerService;
    }

    @PostMapping("/transfer")
    public ApiResponse<TransactionDetailResponse> transfer(
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @RequestHeader(name = "X-Step-Up-Token", required = false) String stepUpToken,
            @Valid @RequestBody InternalTransferRequest req) {
        return ApiResponse.ok("Chuyển tiền thành công",
                accountLedgerService.internalTransfer(idempotencyKey, stepUpToken, req));
    }

    // Issue 8: POST /{id}/reverse has been permanently removed; corrections go through /api/v1/adjustments.

    @GetMapping
    public ApiResponse<PageResponse<Transaction>> searchTransactions(
            @RequestParam(name = "accountId", required = false) Long accountId,
            @RequestParam(name = "type", required = false) TransactionType type,
            @RequestParam(name = "status", required = false) TransactionStatus status,
            @RequestParam(name = "referenceCode", required = false) String referenceCode,
            @RequestParam(name = "fromDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(name = "toDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.ok(accountLedgerService.searchTransactions(
                accountId, type, status, referenceCode, fromDate, toDate, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<TransactionDetailResponse> getDetail(@PathVariable(name = "id") UUID id) {
        return ApiResponse.ok(accountLedgerService.getTransactionDetail(id));
    }
}

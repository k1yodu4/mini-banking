package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.ledger.dto.LedgerDtos.*;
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
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken,
            @Valid @RequestBody InternalTransferRequest req) {
        return ApiResponse.ok("Chuyển tiền thành công",
                accountLedgerService.internalTransfer(idempotencyKey, stepUpToken, req));
    }

    @PostMapping("/{id}/reverse")
    public ApiResponse<TransactionDetailResponse> reverse(
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReverseTransactionRequest req) {
        return ApiResponse.ok("Hoàn tác (đảo bút toán) giao dịch thành công",
                accountLedgerService.reverseTransaction(id, idempotencyKey, req));
    }

    @GetMapping
    public ApiResponse<PageResponse<Transaction>> searchTransactions(
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) TransactionStatus status,
            @RequestParam(required = false) String referenceCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(accountLedgerService.searchTransactions(
                accountId, type, status, referenceCode, fromDate, toDate, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<TransactionDetailResponse> getDetail(@PathVariable UUID id) {
        return ApiResponse.ok(accountLedgerService.getTransactionDetail(id));
    }
}

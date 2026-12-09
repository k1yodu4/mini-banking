package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.LedgerDtos.*;
import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.service.AccountLedgerService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountLedgerService accountLedgerService;

    public AccountController(AccountLedgerService accountLedgerService) {
        this.accountLedgerService = accountLedgerService;
    }

    @PostMapping
    public ApiResponse<Account> openPaymentAccount(@Valid @RequestBody OpenPaymentAccountRequest req) {
        return ApiResponse.ok("Mở tài khoản thanh toán thành công", accountLedgerService.openPaymentAccount(req));
    }

    @GetMapping
    public ApiResponse<List<Account>> listAccounts(
            @RequestParam(defaultValue = "false") boolean includeSystem) {
        return ApiResponse.ok(accountLedgerService.listAccounts(includeSystem));
    }

    @GetMapping("/lookup")
    public ApiResponse<AccountLookupResponse> lookup(@RequestParam String accountNumber) {
        return ApiResponse.ok(accountLedgerService.lookupByAccountNumber(accountNumber));
    }

    @GetMapping("/{id}")
    public ApiResponse<Account> getById(@PathVariable Long id) {
        return ApiResponse.ok(accountLedgerService.getAccountById(id));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<Account> updateStatus(@PathVariable Long id,
                                             @Valid @RequestBody UpdateAccountStatusRequest req) {
        return ApiResponse.ok("Cập nhật trạng thái tài khoản thành công",
                accountLedgerService.updateAccountStatus(id, req));
    }

    @PostMapping("/{id}/initial-deposit")
    public ApiResponse<TransactionDetailResponse> fundInitialBalance(
            @PathVariable Long id,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody InitialDepositRequest req) {
        return ApiResponse.ok("Khởi tạo số dư ban đầu thành công",
                accountLedgerService.fundInitialBalance(id, idempotencyKey, req));
    }
}

package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.LedgerDtos.*;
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

    @GetMapping
    public ApiResponse<List<AccountDto>> listAccounts(
            @RequestParam(name = "includeSystem", defaultValue = "false") boolean includeSystem) {
        return ApiResponse.ok(accountLedgerService.listAccounts(includeSystem));
    }

    @GetMapping("/lookup")
    public ApiResponse<AccountLookupResponse> lookup(@RequestParam(name = "accountNumber") String accountNumber) {
        return ApiResponse.ok(accountLedgerService.lookupByAccountNumber(accountNumber));
    }

    @GetMapping("/{id}")
    public ApiResponse<AccountDto> getById(@PathVariable(name = "id") Long id) {
        return ApiResponse.ok(accountLedgerService.getAccountDtoById(id));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<AccountDto> updateStatus(@PathVariable(name = "id") Long id,
                                                @Valid @RequestBody UpdateAccountStatusRequest req) {
        return ApiResponse.ok("Cập nhật trạng thái tài khoản thành công",
                accountLedgerService.updateAccountStatus(id, req));
    }

    @PostMapping("/{id}/initial-deposit")
    public ApiResponse<TransactionDetailResponse> fundInitialBalance(
            @PathVariable(name = "id") Long id,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody InitialDepositRequest req) {
        return ApiResponse.ok("Khởi tạo số dư ban đầu thành công",
                accountLedgerService.fundInitialBalance(id, idempotencyKey, req));
    }
}

package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.LedgerDtos.AccountOpeningRequestDto;
import com.minibanking.ledger.dto.LedgerDtos.RejectAccountOpeningRequest;
import com.minibanking.ledger.dto.LedgerDtos.SubmitAccountOpeningRequest;
import com.minibanking.ledger.service.AccountLedgerService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/account-requests")
public class AccountRequestController {

    private final AccountLedgerService accountLedgerService;

    public AccountRequestController(AccountLedgerService accountLedgerService) {
        this.accountLedgerService = accountLedgerService;
    }

    @PostMapping
    public ApiResponse<AccountOpeningRequestDto> submitRequest(
            @RequestBody(required = false) SubmitAccountOpeningRequest req) {
        return ApiResponse.ok("Đã gửi yêu cầu mở tài khoản, vui lòng chờ Quản trị viên phê duyệt",
                accountLedgerService.submitAccountOpeningRequest(req));
    }

    @GetMapping("/me")
    public ApiResponse<List<AccountOpeningRequestDto>> myRequests() {
        return ApiResponse.ok(accountLedgerService.listMyAccountRequests());
    }

    @GetMapping
    public ApiResponse<List<AccountOpeningRequestDto>> adminListRequests(
            @RequestParam(name = "status", defaultValue = "PENDING") String status) {
        return ApiResponse.ok(accountLedgerService.adminListAccountRequests(status));
    }

    @PostMapping("/{id}/approve")
    public ApiResponse<AccountOpeningRequestDto> approve(@PathVariable(name = "id") Long id) {
        return ApiResponse.ok("Đã phê duyệt và mở tài khoản thành công",
                accountLedgerService.adminApproveAccountRequest(id));
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<AccountOpeningRequestDto> reject(
            @PathVariable(name = "id") Long id,
            @Valid @RequestBody RejectAccountOpeningRequest req) {
        return ApiResponse.ok("Đã từ chối yêu cầu mở tài khoản",
                accountLedgerService.adminRejectAccountRequest(id, req));
    }
}

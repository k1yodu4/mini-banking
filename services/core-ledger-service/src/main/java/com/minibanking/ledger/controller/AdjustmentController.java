package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.LedgerDtos.CreateAdjustmentRequest;
import com.minibanking.ledger.dto.LedgerDtos.ReviewAdjustmentRequest;
import com.minibanking.ledger.entity.AdjustmentRequest;
import com.minibanking.ledger.service.AccountLedgerService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/adjustments")
public class AdjustmentController {

    private final AccountLedgerService accountLedgerService;

    public AdjustmentController(AccountLedgerService accountLedgerService) {
        this.accountLedgerService = accountLedgerService;
    }

    @GetMapping
    public ApiResponse<List<AdjustmentRequest>> list(
            @RequestParam(name = "status", defaultValue = "ALL") String status) {
        return ApiResponse.ok(accountLedgerService.listAdjustments(status));
    }

    @PostMapping
    public ApiResponse<AdjustmentRequest> create(@Valid @RequestBody CreateAdjustmentRequest req) {
        return ApiResponse.ok("Đã lập đề xuất bút toán điều chỉnh, chờ Kiểm soát viên phê duyệt",
                accountLedgerService.createAdjustmentRequest(req));
    }

    @PostMapping("/{id}/approve")
    public ApiResponse<AdjustmentRequest> approve(
            @PathVariable(name = "id") Long id,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReviewAdjustmentRequest req) {
        return ApiResponse.ok("Đã phê duyệt & hạch toán bút toán điều chỉnh thành công",
                accountLedgerService.approveAdjustmentRequest(id, idempotencyKey, req));
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<AdjustmentRequest> reject(
            @PathVariable(name = "id") Long id,
            @Valid @RequestBody ReviewAdjustmentRequest req) {
        return ApiResponse.ok("Đã từ chối đề xuất bút toán điều chỉnh",
                accountLedgerService.rejectAdjustmentRequest(id, req));
    }
}

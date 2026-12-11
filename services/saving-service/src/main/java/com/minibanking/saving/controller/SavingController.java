package com.minibanking.saving.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.saving.dto.SavingDtos.OpenSavingRequest;
import com.minibanking.saving.dto.SavingDtos.SettleSavingRequest;
import com.minibanking.saving.entity.SavingDeposit;
import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.service.SavingService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/savings")
public class SavingController {

    private final SavingService savingService;

    public SavingController(SavingService savingService) {
        this.savingService = savingService;
    }

    @GetMapping("/products")
    public ApiResponse<List<SavingProduct>> listProducts() {
        return ApiResponse.ok(savingService.listProducts());
    }

    @GetMapping
    public ApiResponse<List<SavingDeposit>> listDeposits() {
        return ApiResponse.ok(savingService.listDeposits());
    }

    @PostMapping
    public ApiResponse<SavingDeposit> openSaving(
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody OpenSavingRequest req) {
        return ApiResponse.ok("Mở sổ tiết kiệm thành công", savingService.openSaving(idempotencyKey, req));
    }

    @PostMapping("/{id}/settle")
    public ApiResponse<SavingDeposit> settleSaving(
            @PathVariable(name = "id") UUID id,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @RequestHeader(name = "X-Step-Up-Token", required = false) String stepUpToken,
            @RequestBody(required = false) SettleSavingRequest req) {
        return ApiResponse.ok("Tất toán sổ tiết kiệm thành công",
                savingService.settleSaving(id, idempotencyKey, stepUpToken, req != null ? req : new SettleSavingRequest()));
    }
}

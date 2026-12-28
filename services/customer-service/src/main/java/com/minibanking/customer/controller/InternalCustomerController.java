package com.minibanking.customer.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.customer.dto.CustomerDtos.InternalEkycRegisterRequest;
import com.minibanking.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/customers")
public class InternalCustomerController {

    private final CustomerService customerService;
    private final String internalSecret;

    public InternalCustomerController(CustomerService customerService,
                                      @Value("${app.internal.secret}") String internalSecret) {
        this.customerService = customerService;
        this.internalSecret = internalSecret;
    }

    @PostMapping("/register-ekyc")
    public ApiResponse<CustomerSummaryDto> registerEkyc(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @Valid @RequestBody InternalEkycRegisterRequest req) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.registerWithEncryptedEkyc(req));
    }

    @GetMapping("/exists-phone")
    public ApiResponse<Boolean> existsPhone(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestParam(name = "phone") String phone) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.existsByPhone(phone));
    }

    @GetMapping("/{id}")
    public ApiResponse<CustomerSummaryDto> getById(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @PathVariable(name = "id") UUID id) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.findSummaryById(id).orElse(null));
    }

    @GetMapping("/by-user/{userId}")
    public ApiResponse<CustomerSummaryDto> getByUserId(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @PathVariable(name = "userId") UUID userId) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.findSummaryByUserId(userId).orElse(null));
    }

    @PostMapping("/batch-by-ids")
    public ApiResponse<Map<UUID, CustomerSummaryDto>> batchByIds(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestBody List<UUID> customerIds) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.batchSummariesByCustomerIds(customerIds));
    }

    @PostMapping("/batch-by-users")
    public ApiResponse<Map<UUID, CustomerSummaryDto>> batchByUsers(
            @RequestHeader(name = "X-Internal-Secret", required = false) String secret,
            @RequestBody List<UUID> userIds) {
        verifySecret(secret);
        return ApiResponse.ok(customerService.batchSummariesByUserIds(userIds));
    }

    private void verifySecret(String secret) {
        if (!internalSecret.equals(secret)) {
            throw BusinessException.forbidden("Invalid internal secret");
        }
    }
}

package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.TopUpDtos.*;
import com.minibanking.ledger.service.TopUpService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/topups")
public class TopUpController {

    private final TopUpService topUpService;

    public TopUpController(TopUpService topUpService) {
        this.topUpService = topUpService;
    }

    @GetMapping("/config")
    public ApiResponse<TopUpConfigResponse> getConfig() {
        return ApiResponse.ok(topUpService.getConfig());
    }

    @PostMapping
    public ApiResponse<TopUpOrderResponse> createOrder(@Valid @RequestBody CreateTopUpRequest req) {
        return ApiResponse.ok("Tạo lệnh nạp tiền thành công", topUpService.createOrder(req));
    }

    @GetMapping("/my")
    public ApiResponse<List<TopUpOrderResponse>> listMyOrders() {
        return ApiResponse.ok(topUpService.listMyOrders());
    }

    @GetMapping("/{orderCode}")
    public ApiResponse<TopUpOrderResponse> getOrder(@PathVariable String orderCode) {
        return ApiResponse.ok(topUpService.getOrderByCode(orderCode));
    }

    /**
     * Public Webhook endpoint called by Payment Gateway.
     * Protected by HMAC-SHA256 signature verification (X-Webhook-Signature).
     */
    @PostMapping("/webhook")
    public ApiResponse<WebhookProcessResult> handleWebhook(
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature,
            @Valid @RequestBody TopUpWebhookRequest req) {
        WebhookProcessResult result = topUpService.handleWebhook(req, signature);
        return ApiResponse.ok(result.message(), result);
    }

    /**
     * Public Webhook endpoint for SePay (https://docs.sepay.vn/tich-hop-webhooks.html).
     * Authenticated via header: Authorization: Apikey <SEPAY_API_KEY>
     */
    @PostMapping("/webhook/sepay")
    public ApiResponse<WebhookProcessResult> handleSePayWebhook(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody SePayWebhookRequest req) {
        WebhookProcessResult result = topUpService.handleSePayWebhook(req, authHeader);
        return ApiResponse.ok(result.message(), result);
    }

    /**
     * Lab simulation endpoint so developers/testers can trigger signed webhooks
     * for SUCCESS, WRONG_AMOUNT, DUPLICATE, WRONG_CONTENT, and LATE_PAYMENT scenarios.
     */
    @PostMapping("/{orderCode}/simulate")
    public ApiResponse<WebhookProcessResult> simulateWebhook(
            @PathVariable String orderCode,
            @RequestBody(required = false) SimulateWebhookRequest req) {
        WebhookProcessResult result = topUpService.simulateWebhook(orderCode, req);
        return ApiResponse.ok(result.message(), result);
    }

    // ---- ADMIN: Manual Review Queue & Late Payment Handling ----

    @GetMapping("/admin/orders")
    public ApiResponse<List<TopUpOrderResponse>> adminListOrders(
            @RequestParam(required = false, defaultValue = "ALL") String status) {
        return ApiResponse.ok(topUpService.adminListOrders(status));
    }

    @PostMapping("/admin/orders/{orderCode}/resolve")
    public ApiResponse<TopUpOrderResponse> adminResolveOrder(
            @PathVariable String orderCode,
            @Valid @RequestBody ResolveTopUpRequest req) {
        return ApiResponse.ok("Đã xử lý lệnh nạp tiền", topUpService.adminResolveOrder(orderCode, req));
    }

    @GetMapping("/admin/unmatched")
    public ApiResponse<List<UnmatchedEventResponse>> adminListUnmatched() {
        return ApiResponse.ok(topUpService.adminListUnmatched());
    }

    @PostMapping("/admin/unmatched/{id}/resolve")
    public ApiResponse<UnmatchedEventResponse> adminResolveUnmatched(
            @PathVariable UUID id,
            @Valid @RequestBody ResolveTopUpRequest req) {
        return ApiResponse.ok("Đã xử lý giao dịch chờ khớp tay", topUpService.adminResolveUnmatched(id, req));
    }
}

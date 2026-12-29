package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.dto.MobileTopUpDtos.*;
import com.minibanking.ledger.service.MobileTopUpService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/mobile-topups")
public class MobileTopUpController {

    private final MobileTopUpService mobileTopUpService;

    public MobileTopUpController(MobileTopUpService mobileTopUpService) {
        this.mobileTopUpService = mobileTopUpService;
    }

    @GetMapping("/config")
    public ApiResponse<MobileTopUpConfigResponse> getConfig() {
        return ApiResponse.ok(mobileTopUpService.getConfig());
    }

    @PostMapping
    public ApiResponse<MobileTopUpOrderResponse> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateMobileTopUpRequest req) {
        MobileTopUpOrderResponse res = mobileTopUpService.createOrder(idempotencyKey, req);
        String msg = "SUCCESS".equals(res.status())
                ? "Nạp thẻ thành công! Mã GD: " + res.carrierRefCode()
                : "PROCESSING".equals(res.status())
                ? "Đơn đã được gửi sang nhà cung cấp và đang xử lý. Mã đơn: " + res.orderCode()
                : "Nạp thẻ thất bại (đã tự động hoàn tiền): " + res.failureReason();
        return ApiResponse.ok(msg, res);
    }

    /**
     * Callback tu Nappay.vn (ho tro ca POST JSON va GET query string).
     * Xac thuc callback_sign = md5(partner_key + order_code), luon tra HTTP 200 "OK".
     */
    @PostMapping("/callback/nappay")
    public String nappayCallbackPost(@RequestBody java.util.Map<String, Object> body) {
        String requestId = body.get("request_id") != null ? String.valueOf(body.get("request_id")) : "";
        String orderCode = body.get("order_code") != null ? String.valueOf(body.get("order_code")) : "";
        String callbackSign = body.get("callback_sign") != null ? String.valueOf(body.get("callback_sign")) : "";
        mobileTopUpService.handleNappayCallback(requestId, orderCode, callbackSign);
        return "OK";
    }

    @GetMapping("/callback/nappay")
    public String nappayCallbackGet(
            @RequestParam(name = "request_id", required = false, defaultValue = "") String requestId,
            @RequestParam(name = "order_code", required = false, defaultValue = "") String orderCode,
            @RequestParam(name = "callback_sign", required = false, defaultValue = "") String callbackSign) {
        mobileTopUpService.handleNappayCallback(requestId, orderCode, callbackSign);
        return "OK";
    }

    @PostMapping("/{orderCode}/sync-status")
    public ApiResponse<MobileTopUpOrderResponse> syncStatus(@PathVariable String orderCode) {
        return ApiResponse.ok("Đã đồng bộ trạng thái từ Nappay.", mobileTopUpService.syncNappayStatus(orderCode));
    }

    @GetMapping("/admin/nappay/products")
    public ApiResponse<Object> getNappayProducts() {
        return ApiResponse.ok(mobileTopUpService.getNappayProducts());
    }

    @GetMapping("/admin/nappay/balance")
    public ApiResponse<Object> getNappayBalance() {
        return ApiResponse.ok(mobileTopUpService.getNappayBalance());
    }

    @GetMapping("/my")
    public ApiResponse<List<MobileTopUpOrderResponse>> listMyOrders() {
        return ApiResponse.ok(mobileTopUpService.listMyOrders());
    }

    @PostMapping("/{orderCode}/cancel")
    public ApiResponse<MobileTopUpOrderResponse> cancelOrder(@PathVariable String orderCode) {
        return ApiResponse.ok("Đã hủy đơn và hoàn tiền vào tài khoản.", mobileTopUpService.cancelOrder(orderCode));
    }

    // ---- ADMIN ----

    @GetMapping("/admin/orders")
    public ApiResponse<List<MobileTopUpOrderResponse>> adminListOrders(
            @RequestParam(required = false, defaultValue = "ALL") String status) {
        return ApiResponse.ok(mobileTopUpService.adminListOrders(status));
    }

    @PostMapping("/admin/orders/{orderCode}/claim")
    public ApiResponse<MobileTopUpOrderResponse> adminClaimOrder(@PathVariable String orderCode) {
        return ApiResponse.ok("Đã nhận đơn thành công.", mobileTopUpService.adminClaimOrder(orderCode));
    }

    @PostMapping("/admin/orders/{orderCode}/complete")
    public ApiResponse<MobileTopUpOrderResponse> adminCompleteOrder(
            @PathVariable String orderCode,
            @Valid @RequestBody CompleteMobileTopUpRequest req) {
        return ApiResponse.ok("Đã hoàn thành nạp thẻ cho khách.", mobileTopUpService.adminCompleteOrder(orderCode, req));
    }

    @PostMapping("/admin/orders/{orderCode}/reject")
    public ApiResponse<MobileTopUpOrderResponse> adminRejectOrder(
            @PathVariable String orderCode,
            @Valid @RequestBody RejectMobileTopUpRequest req) {
        return ApiResponse.ok("Đã từ chối đơn và tự động hoàn tiền cho khách.", mobileTopUpService.adminRejectOrder(orderCode, req));
    }
}

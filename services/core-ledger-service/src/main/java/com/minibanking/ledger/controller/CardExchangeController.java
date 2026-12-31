package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.entity.CardExchangeOrder;
import com.minibanking.ledger.service.CardExchangeService;
import com.minibanking.ledger.service.CardExchangeService.SubmitCardRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/card-exchange")
public class CardExchangeController {

    private final CardExchangeService service;

    public CardExchangeController(CardExchangeService service) {
        this.service = service;
    }

    @GetMapping("/fees")
    public ApiResponse<Object> getFees() {
        return ApiResponse.ok(service.getFees());
    }

    @GetMapping("/my")
    public ApiResponse<List<CardExchangeOrder>> listMy() {
        return ApiResponse.ok(service.listMyOrders());
    }

    @PostMapping
    public ApiResponse<CardExchangeOrder> submit(@RequestBody SubmitCardRequest req) {
        CardExchangeOrder order = service.submitCard(req);
        return ApiResponse.ok(order.getMessage() != null ? order.getMessage() : "Đã gửi thẻ.", order);
    }

    @PostMapping("/{requestId}/check")
    public ApiResponse<CardExchangeOrder> check(@PathVariable String requestId) {
        return ApiResponse.ok("Đã kiểm tra trạng thái thẻ.", service.checkOrder(requestId));
    }

    @PostMapping("/callback/nappay")
    public String callbackPost(@RequestBody Map<String, Object> body) {
        String requestId = body.get("request_id") != null ? String.valueOf(body.get("request_id")) : "";
        String code = body.get("code") != null ? String.valueOf(body.get("code")) : "";
        String serial = body.get("serial") != null ? String.valueOf(body.get("serial")) : "";
        String sign = body.get("callback_sign") != null ? String.valueOf(body.get("callback_sign")) : "";
        service.handleCallback(requestId, code, serial, sign);
        return "OK";
    }

    @GetMapping("/callback/nappay")
    public String callbackGet(
            @RequestParam(name = "request_id", defaultValue = "") String requestId,
            @RequestParam(name = "code", defaultValue = "") String code,
            @RequestParam(name = "serial", defaultValue = "") String serial,
            @RequestParam(name = "callback_sign", defaultValue = "") String sign) {
        service.handleCallback(requestId, code, serial, sign);
        return "OK";
    }
}

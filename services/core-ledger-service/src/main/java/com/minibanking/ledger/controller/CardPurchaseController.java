package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.entity.CardPurchaseOrder;
import com.minibanking.ledger.service.CardPurchaseService;
import com.minibanking.ledger.service.CardPurchaseService.BuyCardRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/card-purchase")
public class CardPurchaseController {

    private final CardPurchaseService service;

    public CardPurchaseController(CardPurchaseService service) {
        this.service = service;
    }

    @GetMapping("/products")
    public ApiResponse<Object> getProducts() {
        return ApiResponse.ok(service.getProducts());
    }

    @GetMapping("/my")
    public ApiResponse<List<CardPurchaseOrder>> listMy() {
        return ApiResponse.ok(service.listMyOrders());
    }

    @PostMapping
    public ApiResponse<CardPurchaseOrder> buy(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody BuyCardRequest req) {
        CardPurchaseOrder order = service.buyCard(idempotencyKey, req);
        return ApiResponse.ok(order.getMessage() != null ? order.getMessage() : "Đã xử lý mua thẻ.", order);
    }

    @PostMapping("/{requestId}/redownload")
    public ApiResponse<CardPurchaseOrder> redownload(@PathVariable String requestId) {
        return ApiResponse.ok("Đã tải lại trạng thái thẻ.", service.redownload(requestId));
    }
}

package com.minibanking.ledger.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class TopUpDtos {

    private TopUpDtos() {}

    public record CreateTopUpRequest(
            @NotBlank(message = "Vui lòng chọn tài khoản nhận")
            String accountNumber,
            @NotNull(message = "Vui lòng nhập số tiền nạp")
            @DecimalMin(value = "1", message = "Số tiền phải lớn hơn 0")
            BigDecimal amount,
            String customerEmail
    ) {}

    public record TopUpConfigResponse(
            BigDecimal minAmount,
            BigDecimal maxAmount,
            BigDecimal dailyLimit,
            BigDecimal dailyUsed,
            BigDecimal dailyRemaining,
            int expiryMinutes,
            String bankName,
            String merchantAccount,
            String merchantName
    ) {}

    public record TopUpOrderResponse(
            UUID id,
            String orderCode,
            UUID userId,
            String customerEmail,
            String destinationAccountNumber,
            BigDecimal amount,
            BigDecimal receivedAmount,
            String status,
            String transferContent,
            String qrImageUrl,
            String bankName,
            String merchantAccount,
            String merchantName,
            String paymentReference,
            UUID transactionId,
            String failureReason,
            String reviewedBy,
            Instant reviewedAt,
            String reviewNote,
            Instant expiresAt,
            Instant paidAt,
            Instant createdAt
    ) {}

    public record TopUpWebhookRequest(
            @NotBlank(message = "Thiếu webhookEventId")
            String webhookEventId,
            String orderCode,
            String transferContent,
            @NotNull(message = "Thiếu số tiền")
            @DecimalMin(value = "0.01", message = "Số tiền phải lớn hơn 0")
            BigDecimal amount,
            String paymentReference
    ) {}

    /**
     * SePay Webhook JSON payload (https://docs.sepay.vn/tich-hop-webhooks.html)
     */
    public record SePayWebhookRequest(
            Long id,
            String gateway,
            String transactionDate,
            String accountNumber,
            String code,
            String content,
            String transferType,
            BigDecimal transferAmount,
            BigDecimal accumulated,
            String subAccount,
            String referenceCode,
            String description
    ) {}

    public record WebhookProcessResult(
            boolean accepted,
            boolean duplicate,
            String status,
            String orderCode,
            String message,
            UUID transactionId
    ) {}

    public record SimulateWebhookRequest(
            @Size(max = 20)
            String scenario, // SUCCESS, WRONG_AMOUNT, DUPLICATE, WRONG_CONTENT, LATE_PAYMENT
            BigDecimal overrideAmount,
            String overrideContent
    ) {}

    public record ResolveTopUpRequest(
            @NotBlank(message = "Vui lòng chọn hướng xử lý (CREDIT hoặc REFUND)")
            String action, // CREDIT or REFUND
            String targetAccountNumber,
            @Size(max = 500)
            String note
    ) {}

    public record UnmatchedEventResponse(
            UUID id,
            String webhookEventId,
            String paymentReference,
            String transferContent,
            BigDecimal amount,
            String status,
            String targetAccountNumber,
            UUID transactionId,
            String reason,
            String reviewNote,
            String reviewedBy,
            Instant reviewedAt,
            Instant receivedAt
    ) {}
}

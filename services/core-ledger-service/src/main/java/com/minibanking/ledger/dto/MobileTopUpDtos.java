package com.minibanking.ledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MobileTopUpDtos {

    private MobileTopUpDtos() {}

    public record MobileTopUpConfigResponse(
            BigDecimal discountRate,
            List<Long> allowedDenominations,
            List<String> carriers
    ) {}

    public record CreateMobileTopUpRequest(
            @NotBlank(message = "Vui lòng chọn tài khoản thanh toán")
            String accountNumber,
            @NotBlank(message = "Vui lòng nhập số điện thoại")
            @Pattern(regexp = "^0\\d{9}$", message = "Số điện thoại Việt Nam phải gồm 10 chữ số bắt đầu bằng 0")
            String phoneNumber,
            @NotBlank(message = "Vui lòng xác nhận lại số điện thoại")
            String confirmPhoneNumber,
            @NotBlank(message = "Vui lòng chọn nhà mạng")
            String carrier,
            @NotNull(message = "Vui lòng chọn mệnh giá")
            BigDecimal faceValue
    ) {}

    public record CompleteMobileTopUpRequest(
            @NotBlank(message = "Vui lòng nhập mã giao dịch nhà mạng để đối soát")
            @Size(max = 120, message = "Mã giao dịch nhà mạng tối đa 120 ký tự")
            String carrierRefCode
    ) {}

    public record RejectMobileTopUpRequest(
            @NotBlank(message = "Bắt buộc nhập lý do từ chối")
            @Size(max = 500, message = "Lý do từ chối tối đa 500 ký tự")
            String reason
    ) {}

    public record MobileTopUpOrderResponse(
            UUID id,
            String orderCode,
            String sourceAccountNumber,
            String sourceAccountName,
            String phoneNumber,
            String carrier,
            BigDecimal faceValue,
            BigDecimal discountRate,
            BigDecimal payableAmount,
            String status,
            boolean refunded,
            UUID debitTransactionId,
            UUID refundTransactionId,
            String claimedBy,
            Instant claimedAt,
            String completedBy,
            Instant completedAt,
            String carrierRefCode,
            String failureReason,
            Instant createdAt
    ) {}
}

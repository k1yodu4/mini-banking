package com.minibanking.customer.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class CustomerDtos {
    private CustomerDtos() {
    }

    @Data
    public static class UpsertCustomerRequest {
        private UUID userId;

        @Pattern(regexp = "^$|\\d{9,12}", message = "Số CCCD/CMND phải gồm 9-12 chữ số")
        private String nationalId;

        @NotBlank(message = "Họ và tên không được để trống")
        private String fullName;

        @Past(message = "Ngày sinh phải là ngày trong quá khứ")
        private LocalDate dateOfBirth;

        @Pattern(regexp = "^$|^[0-9+\\- ]{9,15}$", message = "Số điện thoại không hợp lệ")
        private String phone;

        @Email(message = "Email không hợp lệ")
        private String email;

        private String address;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InternalEkycRegisterRequest {
        @NotNull
        private UUID userId;

        private String nationalId;

        @NotBlank
        private String fullName;

        @Past(message = "Ngày sinh phải là ngày trong quá khứ")
        private LocalDate dateOfBirth;
        private String phone;
        private String email;
        private String address;

        private Double faceMatchScore;
        private String livenessActions;

        // Data URL or Base64 encoded raw bytes
        private String cccdFrontBase64;
        private String liveSelfieBase64;
        private String livenessVideoBase64;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class KycMediaMetadataDto {
        private UUID id;
        private String mediaType;
        private String contentType;
        private String encryptionAlgorithm;
        private String sha256Checksum;
        private long originalSizeBytes;
        private Instant createdAt;
    }
}

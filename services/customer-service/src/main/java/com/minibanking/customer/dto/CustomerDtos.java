package com.minibanking.customer.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.time.LocalDate;
import java.util.UUID;

public final class CustomerDtos {
    private CustomerDtos() {
    }

    @Data
    public static class UpsertCustomerRequest {
        private UUID userId; // Optional for /me, required when Admin creates profile for a user

        @NotBlank(message = "Số CCCD/CMND không được để trống")
        @Pattern(regexp = "\\d{9,12}", message = "Số CCCD/CMND phải gồm 9-12 chữ số")
        private String nationalId;

        @NotBlank(message = "Họ và tên không được để trống")
        private String fullName;

        private LocalDate dateOfBirth;

        @Pattern(regexp = "^$|^[0-9+\\- ]{9,15}$", message = "Số điện thoại không hợp lệ")
        private String phone;

        @Email(message = "Email không hợp lệ")
        private String email;

        private String address;
    }
}

package com.minibanking.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.enums.Role;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {
    }

    @Data
    public static class LoginRequest {
        @NotBlank(message = "Tên đăng nhập không được để trống")
        private String username;

        @NotBlank(message = "Mật khẩu không được để trống")
        private String password;

        private String otpCode;
    }

    @Data
    public static class RegisterEkycRequest {
        @NotBlank(message = "Tên đăng nhập không được để trống")
        @Size(min = 3, max = 50, message = "Tên đăng nhập phải từ 3-50 ký tự")
        private String username;

        @NotBlank(message = "Mật khẩu không được để trống")
        @Size(min = 6, max = 100, message = "Mật khẩu tối thiểu 6 ký tự")
        private String password;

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

        // eKYC Biometrics & Media (Issue 9)
        @NotBlank(message = "Vui lòng tải lên ảnh mặt trước CCCD")
        private String cccdFrontBase64;

        @NotBlank(message = "Vui lòng hoàn tất xác thực khuôn mặt trực tiếp")
        private String liveSelfieBase64;

        private String livenessVideoBase64;

        @NotNull(message = "Thiếu điểm đối chiếu khuôn mặt với CCCD")
        private Double faceMatchScore;

        @NotBlank(message = "Thiếu kết quả kiểm tra cử động khuôn mặt (Liveness)")
        private String livenessActions;

        private boolean requestPaymentAccount = true;
    }

    @Data
    public static class RefreshRequest {
        @NotBlank(message = "Refresh token không được để trống")
        private String refreshToken;
    }

    @Data
    public static class ChangePasswordRequest {
        @NotBlank(message = "Mật khẩu hiện tại không được để trống")
        private String currentPassword;

        @NotBlank(message = "Mật khẩu mới không được để trống")
        @Size(min = 6, max = 100, message = "Mật khẩu mới tối thiểu 6 ký tự")
        private String newPassword;
    }

    @Data
    public static class TotpVerifyRequest {
        @NotBlank(message = "Mã OTP hoặc Mã dự phòng không được để trống")
        private String otpCode;

        private String scope; // TRANSFER, SAVING_SETTLE, ANY
    }

    @Data
    public static class RecoverTotpWithBackupRequest {
        @NotBlank(message = "Vui lòng nhập mật khẩu hiện tại")
        private String password;

        @NotBlank(message = "Vui lòng nhập Mã dự phòng (Backup Code)")
        private String backupCode;
    }

    @Data
    public static class RequestTotpResetRequest {
        @NotBlank(message = "Vui lòng xác nhận mật khẩu tài khoản")
        private String password;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class OneTimeTotpSetupDto {
        private String secret;
        private String otpAuthUri;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TotpStatusResponse {
        private boolean totpEnabled;
        private boolean totpConfirmed;
        private boolean canViewOneTimeSetup;
        private boolean totpResetRequested;
        private long remainingBackupCodes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Enable2faResponse {
        private UserDto user;
        private List<String> oneTimeBackupCodes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StepUpTokenResponse {
        private String stepUpToken;
        private long expiresInSeconds;
        private String scope;
        private boolean usedBackupCode;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class UserDto {
        private UUID id;
        private UUID customerId;
        private String customerCode;
        private String nationalId;
        private String phone;
        private String username;
        private String fullName;
        private String email;
        private Role role;
        private UserStatus status;
        private boolean totpEnabled;
        private boolean totpResetRequested;
        private int failedLoginAttempts;
        private Instant lockedUntil;
        private Instant createdAt;

        public static UserDto from(User u, CustomerSummaryDto cust) {
            // Issue 4: Customer profile is Single Source of Truth whenever linked via customerId
            String resolvedFullName = (cust != null && cust.getFullName() != null) ? cust.getFullName() : u.getFullName();
            String resolvedEmail = (cust != null && cust.getEmail() != null) ? cust.getEmail() : u.getEmail();
            return UserDto.builder()
                    .id(u.getId())
                    .customerId(cust != null ? cust.getId() : u.getCustomerId())
                    .customerCode(cust != null ? cust.getCustomerCode() : null)
                    .nationalId(cust != null ? cust.getNationalId() : null)
                    .phone(cust != null ? cust.getPhone() : null)
                    .username(u.getUsername())
                    .fullName(resolvedFullName)
                    .email(resolvedEmail)
                    .role(u.getRole())
                    .status(u.getStatus())
                    .totpEnabled(u.isTotpEnabled())
                    .totpResetRequested(Boolean.TRUE.equals(u.getTotpResetRequested()))
                    .failedLoginAttempts(u.getFailedLoginAttempts())
                    .lockedUntil(u.getLockedUntil())
                    .createdAt(u.getCreatedAt())
                    .build();
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AuthTokenResponse {
        private boolean requiresOtp;
        private String accessToken;
        private String refreshToken;
        private long expiresInSeconds;
        private UserDto user;
        // Populated ONLY ONCE right after registration (Issue 10)
        private OneTimeTotpSetupDto oneTimeTotpSetup;
    }

    @Data
    public static class AdminCreateUserRequest {
        @NotBlank(message = "Tên đăng nhập không được để trống")
        @Size(min = 3, max = 50)
        private String username;

        @NotBlank(message = "Mật khẩu không được để trống")
        @Size(min = 6, max = 100)
        private String password;

        @NotBlank(message = "Họ tên không được để trống")
        private String fullName;

        @Email(message = "Email không hợp lệ")
        private String email;

        @NotNull(message = "Vai trò không được để trống")
        private Role role;
    }

    @Data
    public static class UpdateUserStatusRequest {
        @NotNull(message = "Trạng thái không được để trống")
        private UserStatus status;
    }

    @Data
    public static class UpdateUserRoleRequest {
        @NotNull(message = "Vai trò không được để trống")
        private Role role;
    }
}

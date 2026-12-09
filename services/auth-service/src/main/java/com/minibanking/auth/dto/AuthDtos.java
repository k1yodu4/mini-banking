package com.minibanking.auth.dto;

import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.common.enums.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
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
    }

    @Data
    public static class RegisterRequest {
        @NotBlank(message = "Tên đăng nhập không được để trống")
        @Size(min = 3, max = 50, message = "Tên đăng nhập phải từ 3-50 ký tự")
        private String username;

        @NotBlank(message = "Mật khẩu không được để trống")
        @Size(min = 6, max = 100, message = "Mật khẩu tối thiểu 6 ký tự")
        private String password;

        @NotBlank(message = "Họ tên không được để trống")
        private String fullName;

        @Email(message = "Email không hợp lệ")
        private String email;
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
        @NotBlank(message = "Mã OTP 6 số không được để trống")
        private String otpCode;

        private String scope; // TRANSFER, SAVING_SETTLE, ANY
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TotpSetupResponse {
        private String secret;
        private String otpAuthUri;
        private boolean totpEnabled;
        private boolean labOtpEnabled;
        private String labOtpHint;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StepUpTokenResponse {
        private String stepUpToken;
        private long expiresInSeconds;
        private String scope;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserDto {
        private UUID id;
        private String username;
        private String fullName;
        private String email;
        private Role role;
        private UserStatus status;
        private boolean totpEnabled;
        private int failedLoginAttempts;
        private Instant lockedUntil;
        private Instant createdAt;

        public static UserDto from(User u) {
            return UserDto.builder()
                    .id(u.getId())
                    .username(u.getUsername())
                    .fullName(u.getFullName())
                    .email(u.getEmail())
                    .role(u.getRole())
                    .status(u.getStatus())
                    .totpEnabled(u.isTotpEnabled())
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
    public static class AuthTokenResponse {
        private String accessToken;
        private String refreshToken;
        private long expiresInSeconds;
        private UserDto user;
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

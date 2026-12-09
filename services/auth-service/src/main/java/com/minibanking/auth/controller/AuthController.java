package com.minibanking.auth.controller;

import com.minibanking.auth.dto.AuthDtos.*;
import com.minibanking.auth.service.AuthService;
import com.minibanking.common.dto.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ApiResponse<AuthTokenResponse> register(@Valid @RequestBody RegisterRequest req) {
        return ApiResponse.ok("Đăng ký thành công", authService.register(req));
    }

    @PostMapping("/login")
    public ApiResponse<AuthTokenResponse> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok("Đăng nhập thành công", authService.login(req));
    }

    @PostMapping("/refresh")
    public ApiResponse<AuthTokenResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        return ApiResponse.ok("Làm mới phiên đăng nhập thành công", authService.refresh(req));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestBody(required = false) Map<String, String> body) {
        String rt = body != null ? body.get("refreshToken") : null;
        authService.logout(rt);
        return ApiResponse.ok("Đăng xuất thành công", null);
    }

    @GetMapping("/me")
    public ApiResponse<UserDto> me() {
        return ApiResponse.ok(authService.getCurrentUser());
    }

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        authService.changePassword(req);
        return ApiResponse.ok("Đổi mật khẩu thành công", null);
    }

    @PostMapping("/2fa/setup")
    public ApiResponse<TotpSetupResponse> setup2fa() {
        return ApiResponse.ok(authService.setup2fa());
    }

    @PostMapping("/2fa/enable")
    public ApiResponse<UserDto> enable2fa(@Valid @RequestBody TotpVerifyRequest req) {
        return ApiResponse.ok("Kích hoạt xác thực 2 lớp thành công", authService.enable2fa(req));
    }

    @PostMapping("/2fa/verify-transaction")
    public ApiResponse<StepUpTokenResponse> verifyTransactionOtp(@Valid @RequestBody TotpVerifyRequest req) {
        return ApiResponse.ok("Xác thực OTP thành công", authService.verifyTransactionOtp(req));
    }
}

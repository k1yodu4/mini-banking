package com.minibanking.auth.controller;

import com.minibanking.auth.dto.AuthDtos.*;
import com.minibanking.auth.service.AuthService;
import com.minibanking.auth.service.EmailOtpService;
import com.minibanking.common.dto.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final EmailOtpService emailOtpService;

    public AuthController(AuthService authService, EmailOtpService emailOtpService) {
        this.authService = authService;
        this.emailOtpService = emailOtpService;
    }

    @PostMapping("/send-email-otp")
    public ApiResponse<Map<String, String>> sendEmailOtp(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        emailOtpService.sendOtp(email);
        return ApiResponse.ok("Đã gửi mã xác nhận tới Gmail (hiệu lực 5 phút)", Map.of("email", email));
    }

    @PostMapping("/verify-email-otp")
    public ApiResponse<Map<String, Boolean>> verifyEmailOtp(@RequestBody Map<String, String> body) {
        boolean ok = emailOtpService.verifyOtp(body.get("email"), body.get("code"));
        return ApiResponse.ok("Xác nhận Gmail thành công", Map.of("verified", ok));
    }

    @PostMapping("/register")
    public ApiResponse<AuthTokenResponse> register(@Valid @RequestBody RegisterEkycRequest req) {
        return ApiResponse.ok("Đăng ký & định danh eKYC thành công", authService.register(req));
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

    @GetMapping("/2fa/status")
    public ApiResponse<TotpStatusResponse> get2faStatus() {
        return ApiResponse.ok(authService.get2faStatus());
    }

    @PostMapping("/2fa/setup")
    public ApiResponse<OneTimeTotpSetupDto> setupOneTime2fa() {
        return ApiResponse.ok(authService.revealOneTime2faSetup());
    }

    @PostMapping("/2fa/enable")
    public ApiResponse<Enable2faResponse> enable2fa(@Valid @RequestBody TotpVerifyRequest req) {
        return ApiResponse.ok("Kích hoạt xác thực 2 lớp thành công. Vui lòng lưu lại Mã dự phòng!",
                authService.confirmAndEnable2fa(req));
    }

    @PostMapping("/2fa/verify-transaction")
    public ApiResponse<StepUpTokenResponse> verifyTransactionOtp(@Valid @RequestBody TotpVerifyRequest req) {
        return ApiResponse.ok("Xác thực OTP thành công", authService.verifyTransactionOtp(req));
    }

    @PostMapping("/2fa/recover-with-backup")
    public ApiResponse<OneTimeTotpSetupDto> recoverWithBackup(@Valid @RequestBody RecoverTotpWithBackupRequest req) {
        return ApiResponse.ok("Đã tạo khóa TOTP mới (chỉ hiển thị 1 lần). Vui lòng quét QR và xác nhận!",
                authService.recoverTotpWithBackupCode(req));
    }

    @PostMapping("/2fa/request-reset")
    public ApiResponse<Void> requestAdminReset(@Valid @RequestBody RequestTotpResetRequest req) {
        authService.requestAdminTotpReset(req);
        return ApiResponse.ok("Đã gửi yêu cầu cấp lại 2FA tới Quản trị viên", null);
    }
}

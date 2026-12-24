package com.minibanking.auth.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.auth.dto.AuthDtos.*;
import com.minibanking.auth.entity.BackupCode;
import com.minibanking.auth.entity.RefreshToken;
import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.auth.repository.BackupCodeRepository;
import com.minibanking.auth.repository.RefreshTokenRepository;
import com.minibanking.auth.repository.UserRepository;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.TotpUtil;
import com.minibanking.common.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String BACKUP_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final BackupCodeRepository backupCodeRepository;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;
    private final EmailOtpService emailOtpService;
    private final ObjectMapper objectMapper;
    private final RestClient customerClient;
    private final RestClient ledgerClient;
    private final String internalSecret;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(10);
    private final SecureRandom secureRandom = new SecureRandom();

    @Value("${app.jwt.access-ttl-seconds:1800}")
    private long accessTtlSeconds;

    @Value("${app.jwt.refresh-ttl-seconds:604800}")
    private long refreshTtlSeconds;

    @Value("${app.jwt.step-up-ttl-seconds:180}")
    private long stepUpTtlSeconds;

    @Value("${app.security.max-failed-attempts:5}")
    private int maxFailedAttempts;

    @Value("${app.security.lock-duration-minutes:15}")
    private int lockDurationMinutes;

    @Value("${app.security.min-face-match-score:45.0}")
    private double minFaceMatchScore;

    public AuthService(UserRepository userRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       BackupCodeRepository backupCodeRepository,
                       JwtUtil jwtUtil,
                       AuditClient auditClient,
                       EmailOtpService emailOtpService,
                       ObjectMapper objectMapper,
                       @Value("${app.services.customer-url:http://localhost:8082}") String customerUrl,
                       @Value("${app.services.ledger-url:http://localhost:8083}") String ledgerUrl,
                       @Value("${app.internal.secret}") String internalSecret) {
        this.userRepository = userRepository;
        this.emailOtpService = emailOtpService;
        this.refreshTokenRepository = refreshTokenRepository;
        this.backupCodeRepository = backupCodeRepository;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
        this.objectMapper = objectMapper;
        this.internalSecret = internalSecret;
        this.customerClient = RestClient.builder().baseUrl(customerUrl).build();
        this.ledgerClient = RestClient.builder().baseUrl(ledgerUrl).build();
    }

    @Transactional
    public void adminDeleteUser(UUID id) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        if (admin.getUserId().equals(id)) {
            throw BusinessException.badRequest("CANNOT_DELETE_SELF", "Không thể tự xóa tài khoản đang đăng nhập của chính mình");
        }
        User user = userRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        userRepository.delete(user);

        auditClient.logAction("USER_DELETED", "USER", id.toString(),
                Map.of("username", user.getUsername(), "role", user.getRole()),
                null,
                "Admin " + admin.getUsername() + " xóa tài khoản @" + user.getUsername());
    }

    @Transactional
    public AuthTokenResponse register(RegisterEkycRequest req) {
        String username = req.getUsername().trim().toLowerCase();
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw BusinessException.conflict("USERNAME_EXISTS", "Tên đăng nhập đã tồn tại");
        }
        if (req.getEmail() != null && !req.getEmail().isBlank()
                && userRepository.existsByEmailIgnoreCase(req.getEmail().trim())) {
            throw BusinessException.conflict("EMAIL_EXISTS", "Gmail/Email này đã được đăng ký trong hệ thống");
        }
        if (!emailOtpService.isEmailVerified(req.getEmail())) {
            throw BusinessException.badRequest("EMAIL_NOT_VERIFIED", "Vui lòng xác nhận mã OTP Gmail trước khi hoàn tất đăng ký");
        }

        // Issue 9: Verify face match score against CCCD portrait & active liveness challenges
        if (req.getFaceMatchScore() == null || req.getFaceMatchScore() < minFaceMatchScore) {
            throw BusinessException.badRequest("FACE_MISMATCH",
                    String.format("Khuôn mặt trực tiếp không khớp với ảnh trên CCCD (Độ tương đồng %.1f%% < mức yêu cầu %.1f%%)",
                            req.getFaceMatchScore() != null ? req.getFaceMatchScore() : 0.0, minFaceMatchScore));
        }

        UUID newUserId = UUID.randomUUID();
        CustomerSummaryDto createdCustomer = createEncryptedCustomerProfile(newUserId, req);

        String secret = TotpUtil.generateBase32Secret();
        User user = User.builder()
                .id(newUserId)
                .customerId(createdCustomer.getId())
                .username(username)
                .passwordHash(passwordEncoder.encode(req.getPassword()))
                .fullName(createdCustomer.getFullName())
                .email(createdCustomer.getEmail())
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .totpSecret(secret)
                .totpEnabled(false)
                .totpSecretShown(true) // Shown ONCE right now in registration response!
                .totpConfirmedAt(null)
                .totpResetRequested(false)
                .build();
        userRepository.save(user);

        // Issue 1 & 2: Submit initial PENDING Payment Account Opening Request for Admin review
        if (req.isRequestPaymentAccount()) {
            submitInitialAccountOpeningRequest(user.getId(), createdCustomer.getId());
        }

        auditClient.logExplicit(
                user.getUsername(),
                user.getRole().name(),
                SecurityContext.getClientIp(),
                "USER_REGISTERED_EKYC",
                "USER",
                user.getId().toString(),
                null,
                UserDto.from(user, createdCustomer),
                "SUCCESS",
                "Đăng ký tài khoản khách hàng kèm xác thực eKYC & khởi tạo TOTP 1 lần"
        );

        AuthTokenResponse tokenRes = issueTokenPair(user, createdCustomer, UUID.randomUUID());
        emailOtpService.consumeVerification(req.getEmail());
        tokenRes.setOneTimeTotpSetup(OneTimeTotpSetupDto.builder()
                .secret(secret)
                .otpAuthUri(TotpUtil.buildOtpAuthUri("MiniBanking", user.getUsername(), secret))
                .build());
        return tokenRes;
    }

    @Transactional(noRollbackFor = BusinessException.class)
    private Optional<User> resolveUserByAccountNumber(String input) {
        if (input == null || !input.matches("\\d{6,30}")) {
            return Optional.empty();
        }
        try {
            String raw = ledgerClient.get()
                    .uri("/api/v1/internal/ledger/accounts/resolve-user?accountNumber=" + input)
                    .header("X-Internal-Secret", internalSecret)
                    .retrieve()
                    .body(String.class);
            ApiResponse<UUID> parsed = objectMapper.readValue(raw, new TypeReference<ApiResponse<UUID>>() {});
            if (parsed != null && parsed.isSuccess() && parsed.getData() != null) {
                return userRepository.findById(parsed.getData());
            }
        } catch (Exception e) {
            log.debug("Account number login lookup skipped for '{}': {}", input, e.getMessage());
        }
        return Optional.empty();
    }

    public AuthTokenResponse login(LoginRequest req) {
        String username = req.getUsername().trim();
        String clientIp = SecurityContext.getClientIp();

        User user = userRepository.findByUsernameIgnoreCase(username)
                .or(() -> resolveUserByAccountNumber(username))
                .orElseThrow(() -> {
                    auditClient.logExplicit(username, "UNKNOWN", clientIp, "LOGIN_FAILED", "USER", username,
                            null, null, "FAILURE", "Đăng nhập thất bại: không tồn tại tài khoản");
                    return BusinessException.unauthorized("Tên đăng nhập hoặc mật khẩu không chính xác");
                });

        if (user.getStatus() == UserStatus.INACTIVE) {
            throw BusinessException.forbidden("Tài khoản chưa được kích hoạt hoặc đã bị vô hiệu hóa");
        }
        if (user.getStatus() == UserStatus.LOCKED) {
            throw new BusinessException("ACCOUNT_LOCKED", 423, "Tài khoản đã bị khóa bởi Quản trị viên");
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now())) {
            throw new BusinessException("ACCOUNT_TEMP_LOCKED", 423,
                    "Tài khoản tạm khóa do nhập sai mật khẩu quá số lần quy định. Mở khóa lúc: " + user.getLockedUntil());
        }

        if (!passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= maxFailedAttempts) {
                user.setLockedUntil(Instant.now().plus(lockDurationMinutes, ChronoUnit.MINUTES));
                userRepository.save(user);
                auditClient.logExplicit(user.getUsername(), user.getRole().name(), clientIp,
                        "USER_TEMP_LOCKED", "USER", user.getId().toString(),
                        null, Map.of("failedAttempts", attempts, "lockedUntil", user.getLockedUntil()),
                        "FAILURE", "Tạm khóa tài khoản do đăng nhập sai " + attempts + " lần");
                throw new BusinessException("ACCOUNT_TEMP_LOCKED", 423,
                        "Đăng nhập sai " + attempts + " lần. Tài khoản bị tạm khóa " + lockDurationMinutes + " phút");
            }
            userRepository.save(user);
            auditClient.logExplicit(user.getUsername(), user.getRole().name(), clientIp,
                    "LOGIN_FAILED", "USER", user.getId().toString(),
                    null, Map.of("failedAttempts", attempts),
                    "FAILURE", "Sai mật khẩu (lần " + attempts + ")");
            int remaining = Math.max(0, maxFailedAttempts - attempts);
            throw BusinessException.unauthorized(
                    "Tên đăng nhập hoặc mật khẩu không chính xác. Bạn còn " + remaining
                            + " lần thử trước khi tài khoản bị tạm khóa " + lockDurationMinutes + " phút.");
        }

        if (user.isTotpEnabled() && user.getTotpSecret() != null) {
            if (req.getOtpCode() == null || req.getOtpCode().isBlank()) {
                return AuthTokenResponse.builder()
                        .requiresOtp(true)
                        .build();
            }
            verifySingleUseTotpOrBackup(user, req.getOtpCode().trim(), "LOGIN");
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        CustomerSummaryDto cust = resolveCustomerForUser(user);
        if (cust != null && user.getCustomerId() == null) {
            user.setCustomerId(cust.getId());
        }
        userRepository.save(user);

        AuthTokenResponse tokens = issueTokenPair(user, cust, UUID.randomUUID());

        auditClient.logExplicit(user.getUsername(), user.getRole().name(), clientIp,
                "USER_LOGIN", "USER", user.getId().toString(),
                null, Map.of("username", user.getUsername(), "role", user.getRole(), "2faVerified", user.isTotpEnabled()),
                "SUCCESS", "Đăng nhập thành công");

        return tokens;
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public AuthTokenResponse refresh(RefreshRequest req) {
        String hash = sha256(req.getRefreshToken());
        RefreshToken existing = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> BusinessException.unauthorized("Refresh token không hợp lệ"));

        if (existing.isReplaced() || existing.isRevoked()) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId());
            auditClient.logExplicit("SYSTEM", "SYSTEM", SecurityContext.getClientIp(),
                    "REFRESH_TOKEN_REUSE_DETECTED", "USER", existing.getUserId().toString(),
                    null, Map.of("familyId", existing.getFamilyId()),
                    "FAILURE", "Phát hiện dùng lại Refresh Token cũ - Thu hồi toàn bộ phiên đăng nhập");
            throw BusinessException.unauthorized("Phát hiện Refresh Token đã qua sử dụng. Phiên đăng nhập đã bị thu hồi.");
        }

        if (existing.getExpiresAt().isBefore(Instant.now())) {
            existing.setRevoked(true);
            refreshTokenRepository.save(existing);
            throw BusinessException.unauthorized("Refresh token đã hết hạn");
        }

        User user = userRepository.findById(existing.getUserId())
                .orElseThrow(() -> BusinessException.unauthorized("Người dùng không tồn tại"));

        if (user.getStatus() != UserStatus.ACTIVE) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId());
            throw BusinessException.forbidden("Tài khoản đang bị khóa");
        }

        existing.setReplaced(true);
        refreshTokenRepository.save(existing);

        CustomerSummaryDto cust = resolveCustomerForUser(user);
        return issueTokenPair(user, cust, existing.getFamilyId());
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        UserPrincipal principal = SecurityContext.get();
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            refreshTokenRepository.findByTokenHash(sha256(rawRefreshToken))
                    .ifPresent(rt -> refreshTokenRepository.revokeFamily(rt.getFamilyId()));
        } else if (principal != null) {
            refreshTokenRepository.revokeAllForUser(principal.getUserId());
        }
        if (principal != null) {
            auditClient.logAction("USER_LOGOUT", "USER", principal.getUserId().toString(),
                    null, null, "Đăng xuất khỏi hệ thống");
        }
    }

    public UserDto getCurrentUser() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));
        return UserDto.from(user, resolveCustomerForUser(user));
    }

    @Transactional
    public void changePassword(ChangePasswordRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (!passwordEncoder.matches(req.getCurrentPassword(), user.getPasswordHash())) {
            throw BusinessException.badRequest("WRONG_PASSWORD", "Mật khẩu hiện tại không chính xác");
        }

        user.setPasswordHash(passwordEncoder.encode(req.getNewPassword()));
        userRepository.save(user);
        refreshTokenRepository.revokeAllForUser(user.getId());

        auditClient.logAction("PASSWORD_CHANGED", "USER", user.getId().toString(),
                null, Map.of("passwordChangedAt", Instant.now()), "Đổi mật khẩu tài khoản");
    }

    // --- Issue 10: One-Time TOTP Setup, Anti-Replay, Backup Codes & Phone-Loss Recovery ---

    public TotpStatusResponse get2faStatus() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));
        long remaining = backupCodeRepository.countByUserIdAndUsedFalse(user.getId());
        boolean canViewOnce = !user.isTotpEnabled()
                && user.getTotpConfirmedAt() == null
                && !Boolean.TRUE.equals(user.getTotpSecretShown());

        return TotpStatusResponse.builder()
                .totpEnabled(user.isTotpEnabled())
                .totpConfirmed(user.getTotpConfirmedAt() != null)
                .canViewOneTimeSetup(canViewOnce)
                .totpResetRequested(Boolean.TRUE.equals(user.getTotpResetRequested()))
                .remainingBackupCodes(remaining)
                .build();
    }

    @Transactional
    public OneTimeTotpSetupDto revealOneTime2faSetup() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (user.isTotpEnabled() || user.getTotpConfirmedAt() != null || Boolean.TRUE.equals(user.getTotpSecretShown())) {
            throw BusinessException.forbidden(
                    "Mã QR / Secret TOTP chỉ được hiển thị đúng 1 lần duy nhất. Nếu mất điện thoại, vui lòng dùng Mã dự phòng hoặc gửi yêu cầu cấp lại 2FA.");
        }

        if (user.getTotpSecret() == null || user.getTotpSecret().isBlank()) {
            user.setTotpSecret(TotpUtil.generateBase32Secret());
        }
        user.setTotpSecretShown(true);
        userRepository.save(user);

        return OneTimeTotpSetupDto.builder()
                .secret(user.getTotpSecret())
                .otpAuthUri(TotpUtil.buildOtpAuthUri("MiniBanking", user.getUsername(), user.getTotpSecret()))
                .build();
    }

    @Transactional
    public Enable2faResponse confirmAndEnable2fa(TotpVerifyRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (user.isTotpEnabled() && user.getTotpConfirmedAt() != null) {
            throw BusinessException.conflict("TOTP_ALREADY_CONFIRMED", "Xác thực 2 lớp TOTP đã được kích hoạt trước đó");
        }
        if (user.getTotpSecret() == null || user.getTotpSecret().isBlank()) {
            throw BusinessException.badRequest("TOTP_NOT_INITIALIZED", "Chưa khởi tạo khóa TOTP");
        }

        String code = req.getOtpCode().trim();
        OptionalLong bucketOpt = TotpUtil.verifyAndMatchBucket(user.getTotpSecret(), code);
        if (bucketOpt.isEmpty()) {
            throw BusinessException.badRequest("INVALID_OTP", "Mã TOTP 6 số không chính xác hoặc đã hết hạn");
        }

        long matchedBucket = bucketOpt.getAsLong();
        if (user.getLastUsedTotpBucket() != null && matchedBucket <= user.getLastUsedTotpBucket()) {
            throw BusinessException.badRequest("OTP_ALREADY_USED", "Mã OTP này đã được sử dụng, vui lòng đợi mã tiếp theo");
        }

        user.setLastUsedTotpBucket(matchedBucket);
        user.setTotpEnabled(true);
        user.setTotpSecretShown(true);
        user.setTotpConfirmedAt(Instant.now());
        user.setTotpResetRequested(false);
        userRepository.save(user);

        List<String> plainBackupCodes = generateAndStoreBackupCodes(user.getId(), 8);

        auditClient.logAction("2FA_CONFIRMED_AND_ENABLED", "USER", user.getId().toString(),
                Map.of("totpEnabled", false), Map.of("totpEnabled", true, "backupCodesIssued", 8),
                "Xác nhận kích hoạt 2FA TOTP & cấp 8 mã dự phòng dùng 1 lần");

        return Enable2faResponse.builder()
                .user(UserDto.from(user, resolveCustomerForUser(user)))
                .oneTimeBackupCodes(plainBackupCodes)
                .build();
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public StepUpTokenResponse verifyTransactionOtp(TotpVerifyRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (!user.isTotpEnabled() || user.getTotpSecret() == null) {
            throw new BusinessException("TOTP_NOT_ENABLED", 403,
                    "Bạn chưa kích hoạt xác thực 2 lớp (2FA TOTP). Vui lòng vào mục Hồ sơ & Bảo mật để kích hoạt trước khi giao dịch.");
        }

        String rawInput = req.getOtpCode().trim();
        boolean usedBackup = verifySingleUseTotpOrBackup(user, rawInput, req.getScope());

        String scope = (req.getScope() != null && !req.getScope().isBlank()) ? req.getScope().trim().toUpperCase() : "ANY";
        String stepUpJwt = jwtUtil.generateStepUpToken(user.getId(), user.getUsername(), user.getRole(), scope, stepUpTtlSeconds);

        return StepUpTokenResponse.builder()
                .stepUpToken(stepUpJwt)
                .expiresInSeconds(stepUpTtlSeconds)
                .scope(scope)
                .usedBackupCode(usedBackup)
                .build();
    }

    private boolean verifySingleUseTotpOrBackup(User user, String rawInput, String scope) {
        if (rawInput.matches("\\d{6}")) {
            OptionalLong bucketOpt = TotpUtil.verifyAndMatchBucket(user.getTotpSecret(), rawInput);
            if (bucketOpt.isEmpty()) {
                auditOtpFailure(user, scope, "Mã TOTP 6 số không chính xác");
                throw BusinessException.badRequest("INVALID_OTP", "Mã xác thực TOTP không chính xác");
            }
            long matchedBucket = bucketOpt.getAsLong();
            if (user.getLastUsedTotpBucket() != null && matchedBucket <= user.getLastUsedTotpBucket()) {
                auditOtpFailure(user, scope, "Phát hiện dùng lại mã TOTP cũ (Replay blocked)");
                throw BusinessException.badRequest("OTP_ALREADY_USED",
                        "Mã OTP này đã được sử dụng! Mỗi mã OTP chỉ dùng được đúng 1 lần, vui lòng đợi mã 6 số tiếp theo.");
            }
            user.setLastUsedTotpBucket(matchedBucket);
            userRepository.save(user);
            return false;
        } else {
            String normalizedBackup = normalizeBackupCode(rawInput);
            BackupCode bc = backupCodeRepository.findByUserIdAndCodeHashAndUsedFalse(user.getId(), sha256(normalizedBackup))
                    .orElseThrow(() -> {
                        auditOtpFailure(user, scope, "Mã dự phòng không hợp lệ hoặc đã dùng");
                        return BusinessException.badRequest("INVALID_BACKUP_CODE",
                                "Mã dự phòng không chính xác hoặc đã được sử dụng");
                    });
            bc.setUsed(true);
            bc.setUsedAt(Instant.now());
            backupCodeRepository.save(bc);
            return true;
        }
    }

    @Transactional
    public OneTimeTotpSetupDto recoverTotpWithBackupCode(RecoverTotpWithBackupRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (!passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            throw BusinessException.badRequest("WRONG_PASSWORD", "Mật khẩu xác nhận không chính xác");
        }

        String normalized = normalizeBackupCode(req.getBackupCode());
        BackupCode bc = backupCodeRepository.findByUserIdAndCodeHashAndUsedFalse(user.getId(), sha256(normalized))
                .orElseThrow(() -> BusinessException.badRequest("INVALID_BACKUP_CODE",
                        "Mã dự phòng không chính xác hoặc đã qua sử dụng"));

        bc.setUsed(true);
        bc.setUsedAt(Instant.now());
        backupCodeRepository.save(bc);
        backupCodeRepository.deleteAllByUserId(user.getId());

        String newSecret = TotpUtil.generateBase32Secret();
        user.setTotpSecret(newSecret);
        user.setTotpEnabled(false);
        user.setTotpConfirmedAt(null);
        user.setLastUsedTotpBucket(null);
        user.setTotpSecretShown(true); // Returned once right now!
        user.setTotpResetRequested(false);
        userRepository.save(user);

        auditClient.logAction("2FA_RECOVERED_BY_BACKUP_CODE", "USER", user.getId().toString(),
                null, Map.of("resetAt", Instant.now()), "Khách hàng cấp lại khóa 2FA TOTP bằng Mã dự phòng");

        return OneTimeTotpSetupDto.builder()
                .secret(newSecret)
                .otpAuthUri(TotpUtil.buildOtpAuthUri("MiniBanking", user.getUsername(), newSecret))
                .build();
    }

    @Transactional
    public void requestAdminTotpReset(RequestTotpResetRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (!passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            throw BusinessException.badRequest("WRONG_PASSWORD", "Mật khẩu tài khoản không chính xác");
        }

        user.setTotpResetRequested(true);
        userRepository.save(user);

        auditClient.logAction("2FA_RESET_REQUESTED", "USER", user.getId().toString(),
                null, Map.of("totpResetRequested", true),
                "Người dùng gửi yêu cầu Quản trị viên cấp lại 2FA do mất thiết bị");
    }

    @Transactional
    public UserDto adminApproveTotpReset(UUID userId) {
        SecurityContext.requireAdmin();
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        backupCodeRepository.deleteAllByUserId(userId);
        user.setTotpSecret(TotpUtil.generateBase32Secret());
        user.setTotpEnabled(false);
        user.setTotpConfirmedAt(null);
        user.setLastUsedTotpBucket(null);
        user.setTotpSecretShown(false); // Allows user to reveal new QR once in /profile!
        user.setTotpResetRequested(false);
        userRepository.save(user);

        UserDto dto = UserDto.from(user, resolveCustomerForUser(user));
        auditClient.logAction("ADMIN_RESET_USER_2FA", "USER", user.getId().toString(),
                Map.of("totpEnabled", true), Map.of("totpEnabled", false, "readyForOneTimeSetup", true),
                "Quản trị viên phê duyệt cấp lại 2FA TOTP cho tài khoản " + user.getUsername());
        return dto;
    }

    // --- Admin User Management (FR-02, FR-17, Issue 4 unified with customerId) ---

    public PageResponse<UserDto> listUsers(Role role, String keyword, int page, int size) {
        SecurityContext.requireAdmin();
        Page<User> result = userRepository.searchUsers(
                role,
                keyword,
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.by(Sort.Direction.DESC, "createdAt"))
        );

        List<UUID> userIds = result.getContent().stream().map(User::getId).toList();
        Map<UUID, CustomerSummaryDto> custByUserId = fetchBatchCustomersByUserIds(userIds);

        List<UserDto> content = result.getContent().stream()
                .map(u -> UserDto.from(u, custByUserId.get(u.getId())))
                .toList();

        return PageResponse.<UserDto>builder()
                .content(content)
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    @Transactional
    public UserDto adminCreateUser(AdminCreateUserRequest req) {
        SecurityContext.requireAdmin();
        String username = req.getUsername().trim().toLowerCase();
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw BusinessException.conflict("USERNAME_EXISTS", "Tên đăng nhập đã tồn tại");
        }
        if (req.getEmail() != null && !req.getEmail().isBlank()
                && userRepository.existsByEmailIgnoreCase(req.getEmail().trim())) {
            throw BusinessException.conflict("EMAIL_EXISTS", "Gmail/Email này đã được đăng ký trong hệ thống");
        }
        if (!emailOtpService.isEmailVerified(req.getEmail())) {
            throw BusinessException.badRequest("EMAIL_NOT_VERIFIED", "Vui lòng xác nhận mã OTP Gmail trước khi hoàn tất đăng ký");
        }

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(req.getPassword()))
                .fullName(req.getFullName().trim())
                .email(req.getEmail())
                .role(req.getRole())
                .status(UserStatus.ACTIVE)
                .totpSecret(TotpUtil.generateBase32Secret())
                .totpEnabled(false)
                .totpSecretShown(false)
                .build();
        userRepository.save(user);

        UserDto dto = UserDto.from(user, null);
        auditClient.logAction("ADMIN_CREATE_USER", "USER", user.getId().toString(),
                null, dto, "Quản trị viên tạo tài khoản người dùng mới");
        return dto;
    }

    @Transactional
    public UserDto adminUpdateStatus(UUID userId, UpdateUserStatusRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (admin.getUserId().equals(userId) && req.getStatus() != UserStatus.ACTIVE) {
            throw BusinessException.badRequest("CANNOT_LOCK_SELF", "Không thể tự khóa tài khoản của chính mình");
        }

        CustomerSummaryDto cust = resolveCustomerForUser(user);
        UserDto oldSnap = UserDto.from(user, cust);
        user.setStatus(req.getStatus());
        if (req.getStatus() == UserStatus.ACTIVE) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
        } else {
            refreshTokenRepository.revokeAllForUser(userId);
        }
        userRepository.save(user);

        UserDto newSnap = UserDto.from(user, cust);
        auditClient.logAction("USER_STATUS_UPDATED", "USER", user.getId().toString(),
                oldSnap, newSnap, "Cập nhật trạng thái tài khoản sang " + req.getStatus());
        return newSnap;
    }

    @Transactional
    public UserDto adminUpdateRole(UUID userId, UpdateUserRoleRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (admin.getUserId().equals(userId) && req.getRole() != Role.ADMIN) {
            throw BusinessException.badRequest("CANNOT_DEMOTE_SELF", "Không thể tự hạ quyền ADMIN của chính mình");
        }

        CustomerSummaryDto cust = resolveCustomerForUser(user);
        UserDto oldSnap = UserDto.from(user, cust);
        user.setRole(req.getRole());
        userRepository.save(user);

        UserDto newSnap = UserDto.from(user, cust);
        auditClient.logAction("USER_ROLE_UPDATED", "USER", user.getId().toString(),
                oldSnap, newSnap, "Phân quyền tài khoản sang " + req.getRole());
        return newSnap;
    }

    // --- Helpers ---

    private List<String> generateAndStoreBackupCodes(UUID userId, int count) {
        backupCodeRepository.deleteAllByUserId(userId);
        List<String> plainCodes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            StringBuilder raw = new StringBuilder(8);
            for (int j = 0; j < 8; j++) {
                raw.append(BACKUP_CHARS.charAt(secureRandom.nextInt(BACKUP_CHARS.length())));
            }
            String formatted = raw.substring(0, 4) + "-" + raw.substring(4, 8);
            plainCodes.add(formatted);
            backupCodeRepository.save(BackupCode.builder()
                    .userId(userId)
                    .codeHash(sha256(raw.toString()))
                    .used(false)
                    .build());
        }
        return plainCodes;
    }

    private String normalizeBackupCode(String input) {
        return input.trim().toUpperCase().replace("-", "").replace(" ", "");
    }

    private void auditOtpFailure(User user, String scope, String reason) {
        auditClient.logExplicit(user.getUsername(), user.getRole().name(), SecurityContext.getClientIp(),
                "OTP_VERIFICATION_FAILED", "USER", user.getId().toString(),
                null, Map.of("scope", scope != null ? scope : "ANY", "reason", reason),
                "FAILURE", reason);
    }

    private CustomerSummaryDto createEncryptedCustomerProfile(UUID userId, RegisterEkycRequest req) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", userId);
        body.put("nationalId", req.getNationalId().trim());
        body.put("fullName", req.getFullName().trim());
        body.put("dateOfBirth", req.getDateOfBirth());
        body.put("phone", req.getPhone());
        body.put("email", req.getEmail());
        body.put("address", req.getAddress());
        body.put("faceMatchScore", req.getFaceMatchScore());
        body.put("livenessActions", req.getLivenessActions());
        body.put("cccdFrontBase64", req.getCccdFrontBase64());
        body.put("liveSelfieBase64", req.getLiveSelfieBase64());
        body.put("livenessVideoBase64", req.getLivenessVideoBase64());

        try {
            String rawJson = customerClient.post()
                    .uri("/api/v1/internal/customers/register-ekyc")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            ApiResponse<CustomerSummaryDto> parsed = objectMapper.readValue(
                    rawJson, new TypeReference<ApiResponse<CustomerSummaryDto>>() {});
            if (!parsed.isSuccess() || parsed.getData() == null) {
                throw BusinessException.badRequest("EKYC_REGISTRATION_FAILED", parsed.getMessage());
            }
            return parsed.getData();
        } catch (HttpStatusCodeException httpEx) {
            try {
                ApiResponse<?> err = objectMapper.readValue(httpEx.getResponseBodyAsString(), ApiResponse.class);
                throw new BusinessException(
                        err.getErrorCode() != null ? err.getErrorCode() : "CUSTOMER_REJECTED",
                        httpEx.getStatusCode().value(),
                        err.getMessage() != null ? err.getMessage() : httpEx.getMessage());
            } catch (BusinessException be) {
                throw be;
            } catch (Exception ignored) {
                throw new BusinessException("CUSTOMER_ERROR", httpEx.getStatusCode().value(), httpEx.getMessage());
            }
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            throw new BusinessException("CUSTOMER_SERVICE_UNAVAILABLE", 503,
                    "Không thể kết nối tới Customer Service để lưu hồ sơ eKYC: " + e.getMessage());
        }
    }

    private void submitInitialAccountOpeningRequest(UUID userId, UUID customerId) {
        try {
            ledgerClient.post()
                    .uri("/api/v1/internal/ledger/account-requests/create-initial")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .body(Map.of(
                            "userId", userId,
                            "customerId", customerId,
                            "requestedAccountType", "PAYMENT"
                    ))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("Initial account request submission deferred (user can request on dashboard): {}", e.getMessage());
        }
    }

    private CustomerSummaryDto resolveCustomerForUser(User user) {
        try {
            String rawJson;
            if (user.getCustomerId() != null) {
                rawJson = customerClient.get()
                        .uri("/api/v1/internal/customers/" + user.getCustomerId())
                        .header("X-Internal-Secret", internalSecret)
                        .retrieve()
                        .body(String.class);
            } else {
                rawJson = customerClient.get()
                        .uri("/api/v1/internal/customers/by-user/" + user.getId())
                        .header("X-Internal-Secret", internalSecret)
                        .retrieve()
                        .body(String.class);
            }
            ApiResponse<CustomerSummaryDto> parsed = objectMapper.readValue(
                    rawJson, new TypeReference<ApiResponse<CustomerSummaryDto>>() {});
            return parsed.getData();
        } catch (Exception e) {
            return null;
        }
    }

    private Map<UUID, CustomerSummaryDto> fetchBatchCustomersByUserIds(List<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        try {
            String rawJson = customerClient.post()
                    .uri("/api/v1/internal/customers/batch-by-users")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .body(userIds)
                    .retrieve()
                    .body(String.class);
            ApiResponse<Map<UUID, CustomerSummaryDto>> parsed = objectMapper.readValue(
                    rawJson, new TypeReference<ApiResponse<Map<UUID, CustomerSummaryDto>>>() {});
            return parsed.getData() != null ? parsed.getData() : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    private AuthTokenResponse issueTokenPair(User user, CustomerSummaryDto cust, UUID familyId) {
        UUID effectiveCustomerId = cust != null ? cust.getId() : user.getCustomerId();
        String accessToken = jwtUtil.generateAccessToken(
                user.getId(), effectiveCustomerId, user.getUsername(), user.getRole(), accessTtlSeconds);

        byte[] randomBytes = new byte[48];
        secureRandom.nextBytes(randomBytes);
        String rawRefresh = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

        RefreshToken rt = RefreshToken.builder()
                .userId(user.getId())
                .tokenHash(sha256(rawRefresh))
                .familyId(familyId)
                .replaced(false)
                .revoked(false)
                .expiresAt(Instant.now().plusSeconds(refreshTtlSeconds))
                .build();
        refreshTokenRepository.save(rt);

        return AuthTokenResponse.builder()
                .accessToken(accessToken)
                .refreshToken(rawRefresh)
                .expiresInSeconds(accessTtlSeconds)
                .user(UserDto.from(user, cust))
                .build();
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

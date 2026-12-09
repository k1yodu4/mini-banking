package com.minibanking.auth.service;

import com.minibanking.auth.dto.AuthDtos.*;
import com.minibanking.auth.entity.RefreshToken;
import com.minibanking.auth.entity.User;
import com.minibanking.auth.entity.UserStatus;
import com.minibanking.auth.repository.RefreshTokenRepository;
import com.minibanking.auth.repository.UserRepository;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.TotpUtil;
import com.minibanking.common.security.UserPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtUtil jwtUtil;
    private final AuditClient auditClient;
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

    @Value("${app.security.lab-otp-enabled:true}")
    private boolean labOtpEnabled;

    @Value("${app.security.lab-otp-code:123456}")
    private String labOtpCode;

    public AuthService(UserRepository userRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       JwtUtil jwtUtil,
                       AuditClient auditClient) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtUtil = jwtUtil;
        this.auditClient = auditClient;
    }

    @Transactional
    public AuthTokenResponse register(RegisterRequest req) {
        String username = req.getUsername().trim().toLowerCase();
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw BusinessException.conflict("USERNAME_EXISTS", "Tên đăng nhập đã tồn tại");
        }

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(req.getPassword()))
                .fullName(req.getFullName().trim())
                .email(req.getEmail() != null ? req.getEmail().trim() : null)
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .totpSecret(TotpUtil.generateBase32Secret())
                .totpEnabled(false)
                .build();
        userRepository.save(user);

        auditClient.logExplicit(
                user.getUsername(),
                user.getRole().name(),
                SecurityContext.getClientIp(),
                "USER_REGISTERED",
                "USER",
                user.getId().toString(),
                null,
                UserDto.from(user),
                "SUCCESS",
                "Khách hàng đăng ký tài khoản mới"
        );

        return issueTokenPair(user, UUID.randomUUID());
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public AuthTokenResponse login(LoginRequest req) {
        String username = req.getUsername().trim();
        String clientIp = SecurityContext.getClientIp();

        User user = userRepository.findByUsernameIgnoreCase(username)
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
            throw BusinessException.unauthorized("Tên đăng nhập hoặc mật khẩu không chính xác");
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        AuthTokenResponse tokens = issueTokenPair(user, UUID.randomUUID());

        auditClient.logExplicit(user.getUsername(), user.getRole().name(), clientIp,
                "USER_LOGIN", "USER", user.getId().toString(),
                null, Map.of("username", user.getUsername(), "role", user.getRole()),
                "SUCCESS", "Đăng nhập thành công");

        return tokens;
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public AuthTokenResponse refresh(RefreshRequest req) {
        String hash = sha256(req.getRefreshToken());
        RefreshToken existing = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> BusinessException.unauthorized("Refresh token không hợp lệ"));

        // Refresh Token Rotation Reuse Detection (NFR 2.5)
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

        return issueTokenPair(user, existing.getFamilyId());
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
        return UserDto.from(user);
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

    @Transactional
    public TotpSetupResponse setup2fa() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (user.getTotpSecret() == null || user.getTotpSecret().isBlank()) {
            user.setTotpSecret(TotpUtil.generateBase32Secret());
            userRepository.save(user);
        }

        String uri = TotpUtil.buildOtpAuthUri("MiniBanking", user.getUsername(), user.getTotpSecret());
        return TotpSetupResponse.builder()
                .secret(user.getTotpSecret())
                .otpAuthUri(uri)
                .totpEnabled(user.isTotpEnabled())
                .labOtpEnabled(labOtpEnabled)
                .labOtpHint(labOtpEnabled ? "Chế độ Lab hỗ trợ cả Google Authenticator và mã OTP test: " + labOtpCode : null)
                .build();
    }

    @Transactional
    public UserDto enable2fa(TotpVerifyRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (user.getTotpSecret() == null) {
            throw BusinessException.badRequest("TOTP_NOT_INITIALIZED", "Vui lòng khởi tạo mã QR 2FA trước");
        }
        if (!TotpUtil.verifyCode(user.getTotpSecret(), req.getOtpCode(), labOtpEnabled, labOtpCode)) {
            throw BusinessException.badRequest("INVALID_OTP", "Mã OTP không chính xác hoặc đã hết hạn");
        }

        user.setTotpEnabled(true);
        userRepository.save(user);

        auditClient.logAction("2FA_ENABLED", "USER", user.getId().toString(),
                Map.of("totpEnabled", false), Map.of("totpEnabled", true), "Kích hoạt xác thực 2 lớp TOTP");
        return UserDto.from(user);
    }

    public StepUpTokenResponse verifyTransactionOtp(TotpVerifyRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        boolean valid = TotpUtil.verifyCode(user.getTotpSecret(), req.getOtpCode(), labOtpEnabled, labOtpCode);
        if (!valid) {
            auditClient.logExplicit(user.getUsername(), user.getRole().name(), SecurityContext.getClientIp(),
                    "OTP_VERIFICATION_FAILED", "USER", user.getId().toString(),
                    null, Map.of("scope", req.getScope() != null ? req.getScope() : "ANY"),
                    "FAILURE", "Xác thực OTP giao dịch nhạy cảm thất bại");
            throw BusinessException.badRequest("INVALID_OTP", "Mã xác thực OTP không chính xác");
        }

        String scope = (req.getScope() != null && !req.getScope().isBlank()) ? req.getScope().trim().toUpperCase() : "ANY";
        String stepUpJwt = jwtUtil.generateStepUpToken(user.getId(), user.getUsername(), user.getRole(), scope, stepUpTtlSeconds);

        return StepUpTokenResponse.builder()
                .stepUpToken(stepUpJwt)
                .expiresInSeconds(stepUpTtlSeconds)
                .scope(scope)
                .build();
    }

    // --- Admin User Management (FR-02, FR-17) ---

    public PageResponse<UserDto> listUsers(Role role, String keyword, int page, int size) {
        SecurityContext.requireAdmin();
        Page<User> result = userRepository.searchUsers(
                role,
                keyword,
                PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))
        );
        return PageResponse.<UserDto>builder()
                .content(result.getContent().stream().map(UserDto::from).toList())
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

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(req.getPassword()))
                .fullName(req.getFullName().trim())
                .email(req.getEmail())
                .role(req.getRole())
                .status(UserStatus.ACTIVE)
                .totpSecret(TotpUtil.generateBase32Secret())
                .totpEnabled(true)
                .build();
        userRepository.save(user);

        auditClient.logAction("ADMIN_CREATE_USER", "USER", user.getId().toString(),
                null, UserDto.from(user), "Quản trị viên tạo tài khoản người dùng mới");
        return UserDto.from(user);
    }

    @Transactional
    public UserDto adminUpdateStatus(UUID userId, UpdateUserStatusRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy người dùng"));

        if (admin.getUserId().equals(userId) && req.getStatus() != UserStatus.ACTIVE) {
            throw BusinessException.badRequest("CANNOT_LOCK_SELF", "Không thể tự khóa tài khoản của chính mình");
        }

        UserDto oldSnap = UserDto.from(user);
        user.setStatus(req.getStatus());
        if (req.getStatus() == UserStatus.ACTIVE) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
        } else {
            refreshTokenRepository.revokeAllForUser(userId);
        }
        userRepository.save(user);

        UserDto newSnap = UserDto.from(user);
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

        UserDto oldSnap = UserDto.from(user);
        user.setRole(req.getRole());
        userRepository.save(user);

        UserDto newSnap = UserDto.from(user);
        auditClient.logAction("USER_ROLE_UPDATED", "USER", user.getId().toString(),
                oldSnap, newSnap, "Phân quyền tài khoản sang " + req.getRole());
        return newSnap;
    }

    private AuthTokenResponse issueTokenPair(User user, UUID familyId) {
        String accessToken = jwtUtil.generateAccessToken(user.getId(), user.getUsername(), user.getRole(), accessTtlSeconds);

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
                .user(UserDto.from(user))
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

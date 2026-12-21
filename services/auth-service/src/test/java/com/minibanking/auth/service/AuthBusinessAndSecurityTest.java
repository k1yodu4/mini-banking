package com.minibanking.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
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
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.TotpUtil;
import com.minibanking.common.security.UserPrincipal;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthBusinessAndSecurityTest {

    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CUST1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String INTERNAL_SECRET = "AuthTestInternalSecret";

    private ObjectMapper objectMapper;
    private JwtUtil jwtUtil;
    private UserRepository userRepo;
    private RefreshTokenRepository refreshRepo;
    private BackupCodeRepository backupRepo;
    private EmailOtpService emailOtpService;
    private AuthService authService;
    private HttpServer stubLedgerServer;

    private final Map<UUID, User> users = new ConcurrentHashMap<>();
    private final Map<String, RefreshToken> refreshByHash = new ConcurrentHashMap<>();
    private final List<BackupCode> backupCodes = Collections.synchronizedList(new ArrayList<>());
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);

    @BeforeEach
    void setUp() throws Exception {
        objectMapper = JsonMapper.builder().findAndAddModules().build();
        jwtUtil = new JwtUtil("AuthUnitTestJwtSecretKeyForMiniBanking2026Secure!");
        users.clear();
        refreshByHash.clear();
        backupCodes.clear();

        User admin = User.builder()
                .id(ADMIN_ID)
                .username("admin")
                .passwordHash(encoder.encode("Admin@123"))
                .fullName("Admin System")
                .email("admin@minibanking.local")
                .role(Role.ADMIN)
                .status(UserStatus.ACTIVE)
                .totpSecret(TotpUtil.generateBase32Secret())
                .totpEnabled(false)
                .totpSecretShown(false)
                .build();
        users.put(ADMIN_ID, admin);

        User cust1 = User.builder()
                .id(CUST1_ID)
                .username("customer1")
                .passwordHash(encoder.encode("Customer@123"))
                .fullName("Nguyen Van An")
                .email("an@minibanking.local")
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .totpSecret(TotpUtil.generateBase32Secret())
                .totpEnabled(false)
                .totpSecretShown(false)
                .build();
        users.put(CUST1_ID, cust1);

        userRepo = mock(UserRepository.class);
        when(userRepo.findById(any(UUID.class))).thenAnswer(i -> Optional.ofNullable(users.get(i.<UUID>getArgument(0))));
        when(userRepo.findByIdForUpdate(any(UUID.class))).thenAnswer(i -> Optional.ofNullable(users.get(i.<UUID>getArgument(0))));
        when(userRepo.findByUsernameIgnoreCase(anyString())).thenAnswer(i ->
                users.values().stream().filter(u -> u.getUsername().equalsIgnoreCase(i.getArgument(0))).findFirst());
        when(userRepo.existsByUsernameIgnoreCase(anyString())).thenAnswer(i ->
                users.values().stream().anyMatch(u -> u.getUsername().equalsIgnoreCase(i.getArgument(0))));
        when(userRepo.existsByEmailIgnoreCase(anyString())).thenAnswer(i ->
                users.values().stream().anyMatch(u -> i.<String>getArgument(0).equalsIgnoreCase(u.getEmail())));
        when(userRepo.save(any(User.class))).thenAnswer(i -> {
            User u = i.getArgument(0);
            if (u.getId() == null) {
                u.setId(UUID.randomUUID());
            }
            users.put(u.getId(), u);
            return u;
        });
        doAnswer(i -> {
            User u = i.getArgument(0);
            users.remove(u.getId());
            return null;
        }).when(userRepo).delete(any(User.class));

        refreshRepo = mock(RefreshTokenRepository.class);
        when(refreshRepo.save(any(RefreshToken.class))).thenAnswer(i -> {
            RefreshToken rt = i.getArgument(0);
            if (rt.getId() == null) {
                rt.setId(UUID.randomUUID());
            }
            refreshByHash.put(rt.getTokenHash(), rt);
            return rt;
        });
        when(refreshRepo.findByTokenHash(anyString())).thenAnswer(i ->
                Optional.ofNullable(refreshByHash.get(i.<String>getArgument(0))));
        doAnswer(i -> {
            UUID famId = i.getArgument(0);
            refreshByHash.values().stream()
                    .filter(r -> famId.equals(r.getFamilyId()))
                    .forEach(r -> r.setRevoked(true));
            return null;
        }).when(refreshRepo).revokeFamily(any(UUID.class));
        doAnswer(i -> {
            UUID uid = i.getArgument(0);
            refreshByHash.values().stream()
                    .filter(r -> uid.equals(r.getUserId()))
                    .forEach(r -> r.setRevoked(true));
            return null;
        }).when(refreshRepo).revokeAllForUser(any(UUID.class));

        backupRepo = mock(BackupCodeRepository.class);
        when(backupRepo.save(any(BackupCode.class))).thenAnswer(i -> {
            BackupCode bc = i.getArgument(0);
            if (bc.getId() == null) {
                bc.setId(UUID.randomUUID());
            }
            backupCodes.removeIf(existing -> existing.getId().equals(bc.getId()));
            backupCodes.add(bc);
            return bc;
        });
        when(backupRepo.findByUserIdAndCodeHashAndUsedFalse(any(UUID.class), anyString())).thenAnswer(i -> {
            UUID uid = i.getArgument(0);
            String hash = i.getArgument(1);
            return backupCodes.stream()
                    .filter(b -> uid.equals(b.getUserId()) && hash.equals(b.getCodeHash()) && !b.isUsed())
                    .findFirst();
        });
        when(backupRepo.countByUserIdAndUsedFalse(any(UUID.class))).thenAnswer(i ->
                backupCodes.stream().filter(b -> i.getArgument(0).equals(b.getUserId()) && !b.isUsed()).count());
        doAnswer(i -> {
            UUID uid = i.getArgument(0);
            backupCodes.removeIf(b -> uid.equals(b.getUserId()));
            return null;
        }).when(backupRepo).deleteAllByUserId(any(UUID.class));

        emailOtpService = new EmailOtpService();
        ReflectionTestUtils.setField(emailOtpService, "userRepository", userRepo);

        // Lightweight local HTTP stub for core-ledger account-number resolution
        stubLedgerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stubLedgerServer.createContext("/api/v1/internal/ledger/accounts/resolve-user", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            UUID matched = (query != null && query.contains("190200000001")) ? CUST1_ID : null;
            byte[] body = objectMapper.writeValueAsBytes(ApiResponse.ok(matched));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        stubLedgerServer.start();
        String ledgerBaseUrl = "http://127.0.0.1:" + stubLedgerServer.getAddress().getPort();

        AuditClient noOpAudit = new AuditClient("http://127.0.0.1:0", INTERNAL_SECRET) {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {}
        };

        authService = new AuthService(
                userRepo, refreshRepo, backupRepo, jwtUtil, noOpAudit,
                emailOtpService, objectMapper, "http://127.0.0.1:0", ledgerBaseUrl, INTERNAL_SECRET
        );
        ReflectionTestUtils.setField(authService, "accessTtlSeconds", 1800L);
        ReflectionTestUtils.setField(authService, "refreshTtlSeconds", 604800L);
        ReflectionTestUtils.setField(authService, "stepUpTtlSeconds", 180L);
        ReflectionTestUtils.setField(authService, "maxFailedAttempts", 5);
        ReflectionTestUtils.setField(authService, "lockDurationMinutes", 15);
        ReflectionTestUtils.setField(authService, "minFaceMatchScore", 45.0);
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
        if (stubLedgerServer != null) {
            stubLedgerServer.stop(0);
        }
    }

    @Test
    void login_succeedsWithUsernameAndWithBankAccountNumber() {
        LoginRequest byUsername = new LoginRequest();
        byUsername.setUsername("customer1");
        byUsername.setPassword("Customer@123");
        AuthTokenResponse res1 = authService.login(byUsername);
        assertNotNull(res1.getAccessToken());
        assertEquals("customer1", res1.getUser().getUsername());

        LoginRequest byAccountNumber = new LoginRequest();
        byAccountNumber.setUsername("190200000001");
        byAccountNumber.setPassword("Customer@123");
        AuthTokenResponse res2 = authService.login(byAccountNumber);
        assertNotNull(res2.getAccessToken());
        assertEquals(CUST1_ID, res2.getUser().getId());
    }

    @Test
    void login_bruteForceProtection_temporarilyLocksAccountAfterFiveFailedAttempts() {
        LoginRequest wrong = new LoginRequest();
        wrong.setUsername("customer1");
        wrong.setPassword("WrongPass!");

        for (int i = 1; i <= 4; i++) {
            BusinessException ex = assertThrows(BusinessException.class, () -> authService.login(wrong));
            assertEquals(401, ex.getHttpStatus());
        }

        // 5th failed attempt triggers HTTP 423 ACCOUNT_TEMP_LOCKED
        BusinessException lockEx = assertThrows(BusinessException.class, () -> authService.login(wrong));
        assertEquals(423, lockEx.getHttpStatus());
        assertEquals("ACCOUNT_TEMP_LOCKED", lockEx.getErrorCode());

        // Even with the right password immediately afterwards, locked account stays blocked!
        LoginRequest right = new LoginRequest();
        right.setUsername("customer1");
        right.setPassword("Customer@123");
        BusinessException stillLocked = assertThrows(BusinessException.class, () -> authService.login(right));
        assertEquals(423, stillLocked.getHttpStatus());
    }

    @Test
    void totp2fa_enforcesOneTimeRevealAntiReplayAndSingleUseBackupCode() {
        SecurityContext.set(UserPrincipal.builder()
                .userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build(), "127.0.0.1");

        // 1. Reveal QR / Secret once -> second call is strictly forbidden
        OneTimeTotpSetupDto setup = authService.revealOneTime2faSetup();
        assertNotNull(setup.getSecret());
        assertEquals(403, assertThrows(BusinessException.class, () -> authService.revealOneTime2faSetup()).getHttpStatus());

        // 2. Confirm 2FA with current valid TOTP code -> issues 8 single-use backup codes
        String currentCode = TotpUtil.generateCurrentCode(setup.getSecret());
        TotpVerifyRequest confirmReq = new TotpVerifyRequest();
        confirmReq.setOtpCode(currentCode);
        Enable2faResponse enabled = authService.confirmAndEnable2fa(confirmReq);
        assertTrue(enabled.getUser().isTotpEnabled());
        assertEquals(8, enabled.getOneTimeBackupCodes().size());

        // 3. Replaying the exact same 30-second TOTP code for transaction step-up is blocked!
        TotpVerifyRequest replayTotp = new TotpVerifyRequest();
        replayTotp.setOtpCode(currentCode);
        replayTotp.setScope("TRANSFER");
        BusinessException replayEx = assertThrows(BusinessException.class, () ->
                authService.verifyTransactionOtp(replayTotp));
        assertEquals("OTP_ALREADY_USED", replayEx.getErrorCode());

        // 4. Backup code works once for Step-Up OTP, then second use is rejected
        String backup1 = enabled.getOneTimeBackupCodes().get(0);
        TotpVerifyRequest backupVerify = new TotpVerifyRequest();
        backupVerify.setOtpCode(backup1);
        backupVerify.setScope("TRANSFER");
        StepUpTokenResponse stepUpRes = authService.verifyTransactionOtp(backupVerify);
        assertTrue(stepUpRes.isUsedBackupCode());
        assertNotNull(stepUpRes.getStepUpToken());

        BusinessException backupReplayEx = assertThrows(BusinessException.class, () ->
                authService.verifyTransactionOtp(backupVerify));
        assertEquals("INVALID_BACKUP_CODE", backupReplayEx.getErrorCode());
    }

    @Test
    void refreshToken_rotatesTokenAndRevokesEntireFamilyOnReuseAttack() {
        LoginRequest loginReq = new LoginRequest();
        loginReq.setUsername("customer1");
        loginReq.setPassword("Customer@123");
        AuthTokenResponse initial = authService.login(loginReq);

        // Legitimate rotation 1: refresh1 -> refresh2
        RefreshRequest r1 = new RefreshRequest();
        r1.setRefreshToken(initial.getRefreshToken());
        AuthTokenResponse rotated = authService.refresh(r1);
        assertNotEquals(initial.getRefreshToken(), rotated.getRefreshToken());

        // Attacker replays stolen refresh1 -> triggers family revocation!
        BusinessException reuseEx = assertThrows(BusinessException.class, () -> authService.refresh(r1));
        assertEquals(401, reuseEx.getHttpStatus());

        // Now even refresh2 in the same family is revoked and unusable!
        RefreshRequest r2 = new RefreshRequest();
        r2.setRefreshToken(rotated.getRefreshToken());
        assertEquals(401, assertThrows(BusinessException.class, () -> authService.refresh(r2)).getHttpStatus());
    }

    @Test
    void adminSelfProtectionRbacAnd2faResetRules() {
        // Customer cannot call admin endpoints
        SecurityContext.set(UserPrincipal.builder()
                .userId(CUST1_ID).username("customer1").role(Role.CUSTOMER).build(), "127.0.0.1");
        assertEquals(403, assertThrows(BusinessException.class, () -> authService.adminDeleteUser(ADMIN_ID)).getHttpStatus());

        // Admin cannot delete, lock, or demote self
        SecurityContext.set(UserPrincipal.builder()
                .userId(ADMIN_ID).username("admin").role(Role.ADMIN).build(), "127.0.0.1");
        assertEquals("CANNOT_DELETE_SELF",
                assertThrows(BusinessException.class, () -> authService.adminDeleteUser(ADMIN_ID)).getErrorCode());

        UpdateUserStatusRequest lockSelf = new UpdateUserStatusRequest();
        lockSelf.setStatus(UserStatus.LOCKED);
        assertEquals("CANNOT_LOCK_SELF",
                assertThrows(BusinessException.class, () -> authService.adminUpdateStatus(ADMIN_ID, lockSelf)).getErrorCode());

        UpdateUserRoleRequest demoteSelf = new UpdateUserRoleRequest();
        demoteSelf.setRole(Role.CUSTOMER);
        assertEquals("CANNOT_DEMOTE_SELF",
                assertThrows(BusinessException.class, () -> authService.adminUpdateRole(ADMIN_ID, demoteSelf)).getErrorCode());

        // Admin reset 2FA clears totpEnabled and allows fresh one-time QR reveal
        users.get(CUST1_ID).setTotpEnabled(true);
        users.get(CUST1_ID).setTotpSecretShown(true);
        users.get(CUST1_ID).setTotpConfirmedAt(Instant.now());
        UserDto resetDto = authService.adminApproveTotpReset(CUST1_ID);
        assertFalse(resetDto.isTotpEnabled());
        assertFalse(Boolean.TRUE.equals(users.get(CUST1_ID).getTotpSecretShown()));

        // Admin deletes another user cleanly
        authService.adminDeleteUser(CUST1_ID);
        assertFalse(users.containsKey(CUST1_ID));
    }

    @Test
    void emailOtpAndEkycRegistration_enforcesCooldownAttemptLimitEmailVerificationAndFaceScore() {
        // Invalid email rejected
        assertEquals("EMAIL_INVALID",
                assertThrows(BusinessException.class, () -> emailOtpService.sendOtp("not-an-email")).getErrorCode());

        String targetEmail = "newuser@gmail.com";
        emailOtpService.sendOtp(targetEmail);

        // Immediate resend blocked by 60-second cooldown
        assertEquals("OTP_COOLDOWN",
                assertThrows(BusinessException.class, () -> emailOtpService.sendOtp(targetEmail)).getErrorCode());

        // Registration before verifying email OTP is blocked
        RegisterEkycRequest reg = new RegisterEkycRequest();
        reg.setUsername("newuser1");
        reg.setPassword("Pass@123");
        reg.setNationalId("001200099999");
        reg.setFullName("Le Van Moi");
        reg.setEmail(targetEmail);
        reg.setFaceMatchScore(30.0);
        reg.setLivenessActions("BLINK");
        reg.setCccdFrontBase64("data:image/jpeg;base64,AA==");
        reg.setLiveSelfieBase64("data:image/jpeg;base64,AA==");

        assertEquals("EMAIL_NOT_VERIFIED",
                assertThrows(BusinessException.class, () -> authService.register(reg)).getErrorCode());

        // 5 wrong OTP attempts lock & purge the OTP entry
        for (int i = 1; i <= 4; i++) {
            assertEquals("OTP_MISMATCH",
                    assertThrows(BusinessException.class, () -> emailOtpService.verifyOtp(targetEmail, "000000")).getErrorCode());
        }
        assertEquals("OTP_LOCKED",
                assertThrows(BusinessException.class, () -> emailOtpService.verifyOtp(targetEmail, "000000")).getErrorCode());

        // Fresh OTP verified, but low faceMatchScore (< 45.0) is rejected with FACE_MISMATCH
        String email2 = "newuser2@gmail.com";
        emailOtpService.sendOtp(email2);
        Map<String, ?> internalStore = (Map<String, ?>) ReflectionTestUtils.getField(emailOtpService, "otpStore");
        Object entry = Objects.requireNonNull(internalStore).get(email2);
        String realCode = (String) ReflectionTestUtils.getField(entry, "code");
        assertTrue(emailOtpService.verifyOtp(email2, realCode));

        reg.setEmail(email2);
        assertEquals("FACE_MISMATCH",
                assertThrows(BusinessException.class, () -> authService.register(reg)).getErrorCode());
    }
}

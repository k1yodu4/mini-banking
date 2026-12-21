package com.minibanking.auth.service;

import com.minibanking.auth.repository.UserRepository;
import com.minibanking.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class EmailOtpService {

    private static final Logger log = LoggerFactory.getLogger(EmailOtpService.class);
    private static final long OTP_TTL_MINUTES = 5;
    private static final long VERIFIED_TTL_MINUTES = 20;
    private static final long RESEND_COOLDOWN_SECONDS = 60;
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static class OtpEntry {
        final String code;
        final Instant createdAt;
        Instant expiresAt;
        int failedAttempts;
        boolean verified;

        OtpEntry(String code, Instant createdAt, Instant expiresAt) {
            this.code = code;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.failedAttempts = 0;
            this.verified = false;
        }
    }

    private final Map<String, OtpEntry> otpStore = new ConcurrentHashMap<>();

    @Autowired
    private UserRepository userRepository;

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String mailFrom;

    public void sendOtp(String email) {
        if (email == null || !email.trim().matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$")) {
            throw BusinessException.badRequest("EMAIL_INVALID", "Địa chỉ Gmail/Email không hợp lệ.");
        }
        String normalized = email.trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalized)) {
            throw BusinessException.conflict("EMAIL_EXISTS", "Gmail/Email này đã được đăng ký trong hệ thống.");
        }
        Instant now = Instant.now();

        OtpEntry existing = otpStore.get(normalized);
        if (existing != null && !now.isAfter(existing.createdAt.plusSeconds(RESEND_COOLDOWN_SECONDS))) {
            long waitSec = ChronoUnit.SECONDS.between(now, existing.createdAt.plusSeconds(RESEND_COOLDOWN_SECONDS));
            throw BusinessException.badRequest("OTP_COOLDOWN",
                    "Vui lòng đợi " + Math.max(1, waitSec) + " giây trước khi gửi lại mã.");
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        otpStore.put(normalized, new OtpEntry(code, now, now.plus(OTP_TTL_MINUTES, ChronoUnit.MINUTES)));

        if (mailSender != null && mailFrom != null && !mailFrom.isBlank()) {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(mailFrom);
                msg.setTo(normalized);
                msg.setSubject("Mini-Banking - Mã xác nhận đăng ký tài khoản");
                msg.setText("Mã xác nhận Gmail của bạn là: " + code + "\nMã có hiệu lực trong " + OTP_TTL_MINUTES + " phút.");
                mailSender.send(msg);
                log.info("[EMAIL-OTP] Đã gửi email xác nhận tới {}", normalized);
            } catch (Exception e) {
                otpStore.remove(normalized);
                log.error("[EMAIL-OTP] Lỗi gửi email tới {}: {}", normalized, e.getMessage());
                throw BusinessException.badRequest("EMAIL_SEND_FAILED", "Không thể gửi email xác nhận. Vui lòng kiểm tra cấu hình SMTP.");
            }
        } else {
            log.info("[EMAIL-OTP] (Chưa cấu hình SMTP) Mã xác nhận cho {} là: {} (hết hạn sau {} phút)", normalized, code, OTP_TTL_MINUTES);
        }
    }

    public boolean verifyOtp(String email, String code) {
        if (email == null || code == null) {
            throw BusinessException.badRequest("OTP_INVALID", "Vui lòng nhập đầy đủ email và mã xác nhận.");
        }
        String normalized = email.trim().toLowerCase();
        OtpEntry entry = otpStore.get(normalized);
        if (entry == null) {
            throw BusinessException.badRequest("OTP_NOT_FOUND", "Chưa gửi mã xác nhận cho email này.");
        }
        if (Instant.now().isAfter(entry.expiresAt)) {
            otpStore.remove(normalized);
            throw BusinessException.badRequest("OTP_EXPIRED", "Mã xác nhận đã hết hạn. Vui lòng gửi lại mã mới.");
        }
        if (!entry.code.equals(code.trim())) {
            entry.failedAttempts++;
            if (entry.failedAttempts >= MAX_FAILED_ATTEMPTS) {
                otpStore.remove(normalized);
                throw BusinessException.badRequest("OTP_LOCKED", "Bạn đã nhập sai quá 5 lần. Vui lòng gửi lại mã mới.");
            }
            throw BusinessException.badRequest("OTP_MISMATCH", "Mã xác nhận không đúng.");
        }
        entry.verified = true;
        entry.expiresAt = Instant.now().plus(VERIFIED_TTL_MINUTES, ChronoUnit.MINUTES);
        return true;
    }

    public boolean isEmailVerified(String email) {
        if (email == null) return false;
        String normalized = email.trim().toLowerCase();
        OtpEntry entry = otpStore.get(normalized);
        if (entry == null) return false;
        if (Instant.now().isAfter(entry.expiresAt)) {
            otpStore.remove(normalized);
            return false;
        }
        return entry.verified;
    }

    public void consumeVerification(String email) {
        if (email != null) {
            otpStore.remove(email.trim().toLowerCase());
        }
    }
}

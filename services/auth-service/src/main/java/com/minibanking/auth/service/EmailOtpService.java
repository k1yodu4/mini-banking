package com.minibanking.auth.service;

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
    private static final SecureRandom RANDOM = new SecureRandom();

    private static class OtpEntry {
        final String code;
        final Instant expiresAt;
        boolean verified;

        OtpEntry(String code, Instant expiresAt) {
            this.code = code;
            this.expiresAt = expiresAt;
            this.verified = false;
        }
    }

    private final Map<String, OtpEntry> otpStore = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String mailFrom;

    public void sendOtp(String email) {
        if (email == null || !email.trim().matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$")) {
            throw BusinessException.badRequest("EMAIL_INVALID", "Địa chỉ Gmail/Email không hợp lệ.");
        }
        String normalized = email.trim().toLowerCase();
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        otpStore.put(normalized, new OtpEntry(code, Instant.now().plus(OTP_TTL_MINUTES, ChronoUnit.MINUTES)));
        log.info("[EMAIL-OTP] Mã xác nhận cho {} là: {} (hết hạn sau {} phút)", normalized, code, OTP_TTL_MINUTES);

        if (mailSender != null && mailFrom != null && !mailFrom.isBlank()) {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(mailFrom);
                msg.setTo(normalized);
                msg.setSubject("Mini-Banking - Mã xác nhận đăng ký tài khoản");
                msg.setText("Mã xác nhận Gmail của bạn là: " + code + "\nMã có hiệu lực trong " + OTP_TTL_MINUTES + " phút.");
                mailSender.send(msg);
                log.info("[EMAIL-OTP] Đã gửi email tới {}", normalized);
            } catch (Exception e) {
                log.error("[EMAIL-OTP] Lỗi gửi email tới {}: {}", normalized, e.getMessage());
            }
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
            throw BusinessException.badRequest("OTP_MISMATCH", "Mã xác nhận không đúng.");
        }
        entry.verified = true;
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

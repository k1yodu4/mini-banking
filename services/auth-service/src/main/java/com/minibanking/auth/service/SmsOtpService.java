package com.minibanking.auth.service;

import com.minibanking.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SmsOtpService {

    private static final Logger log = LoggerFactory.getLogger(SmsOtpService.class);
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
    private final RestClient restClient = RestClient.create();

    @Value("${app.esms.api-url:http://rest.esms.vn/MainService.svc/json/SendMultipleMessage_V4_post_json/}")
    private String esmsApiUrl;

    @Value("${app.esms.api-key:}")
    private String apiKey;

    @Value("${app.esms.secret-key:}")
    private String secretKey;

    @Value("${app.esms.brandname:Baotrixemay}")
    private String brandname;

    @Value("${app.esms.sms-type:2}")
    private String smsType;

    public String normalizePhone(String phone) {
        if (phone == null) return "";
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.startsWith("84") && digits.length() >= 11) {
            digits = "0" + digits.substring(2);
        }
        return digits;
    }

    public void sendOtp(String phone) {
        String normalized = normalizePhone(phone);
        if (!normalized.matches("^0[35789]\\d{8}$")) {
            throw BusinessException.badRequest("PHONE_INVALID",
                    "Số điện thoại không hợp lệ (cần gồm 10 chữ số, bắt đầu bằng 03/05/07/08/09).");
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

        if (apiKey != null && !apiKey.isBlank() && secretKey != null && !secretKey.isBlank()) {
            try {
                Map<String, Object> payload = new HashMap<>();
                payload.put("ApiKey", apiKey);
                payload.put("SecretKey", secretKey);
                payload.put("Phone", normalized);
                payload.put("Content", "Ma xac thuc Mini-Banking cua ban la: " + code + ". Hieu luc trong " + OTP_TTL_MINUTES + " phut.");
                payload.put("Brandname", brandname);
                payload.put("SmsType", smsType);
                payload.put("IsUnicode", "0");

                String response = restClient.post()
                        .uri(esmsApiUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .body(String.class);

                log.info("[ESMS-OTP] Đã gửi OTP tới {} | phản hồi eSMS: {}", normalized, response);
            } catch (Exception e) {
                otpStore.remove(normalized);
                log.error("[ESMS-OTP] Lỗi gọi API eSMS tới {}: {}", normalized, e.getMessage());
                throw BusinessException.badRequest("SMS_SEND_FAILED",
                        "Không thể gửi mã xác nhận qua eSMS. Vui lòng kiểm tra cấu hình ESMS_API_KEY / ESMS_SECRET_KEY.");
            }
        } else {
            log.info("[ESMS-OTP] (Chưa cấu hình ESMS_API_KEY) Mã xác nhận cho {} là: {} (hết hạn sau {} phút)",
                    normalized, code, OTP_TTL_MINUTES);
        }
    }

    public boolean verifyOtp(String phone, String code) {
        String normalized = normalizePhone(phone);
        if (normalized.isEmpty() || code == null || code.trim().isEmpty()) {
            throw BusinessException.badRequest("OTP_INVALID", "Vui lòng nhập đầy đủ số điện thoại và mã xác nhận.");
        }
        OtpEntry entry = otpStore.get(normalized);
        if (entry == null) {
            throw BusinessException.badRequest("OTP_NOT_FOUND", "Chưa gửi mã xác nhận cho số điện thoại này.");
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

    public boolean isPhoneVerified(String phone) {
        String normalized = normalizePhone(phone);
        if (normalized.isEmpty()) return false;
        OtpEntry entry = otpStore.get(normalized);
        if (entry == null) return false;
        if (Instant.now().isAfter(entry.expiresAt)) {
            otpStore.remove(normalized);
            return false;
        }
        return entry.verified;
    }

    public void consumeVerification(String phone) {
        String normalized = normalizePhone(phone);
        if (!normalized.isEmpty()) {
            otpStore.remove(normalized);
        }
    }
}


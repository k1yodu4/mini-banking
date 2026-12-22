package com.minibanking.common.security;

import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

public class JwtUtil {
    public static final String TOKEN_TYPE_ACCESS = "ACCESS";
    public static final String TOKEN_TYPE_STEP_UP = "STEP_UP_OTP";

    private final SecretKey secretKey;

    public JwtUtil(String secret) {
        if (secret == null || secret.trim().getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException(
                    "JWT_SECRET must be configured in .env / environment and be at least 32 characters (256-bit)");
        }
        this.secretKey = Keys.hmacShaKeyFor(secret.trim().getBytes(StandardCharsets.UTF_8));
    }

    public String generateAccessToken(UUID userId, String username, Role role, long ttlSeconds) {
        return generateAccessToken(userId, null, username, role, ttlSeconds);
    }

    public String generateAccessToken(UUID userId, UUID customerId, String username, Role role, long ttlSeconds) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId.toString())
                .claim("username", username)
                .claim("role", role.name())
                .claim("tokenType", TOKEN_TYPE_ACCESS)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)));
        if (customerId != null) {
            builder.claim("customerId", customerId.toString());
        }
        return builder.signWith(secretKey).compact();
    }

    public String generateStepUpToken(UUID userId, String username, Role role, String scope, long ttlSeconds) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId.toString())
                .claim("username", username)
                .claim("role", role.name())
                .claim("tokenType", TOKEN_TYPE_STEP_UP)
                .claim("otpScope", scope != null ? scope : "ANY")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)))
                .signWith(secretKey)
                .compact();
    }

    public JwtClaims parseToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String roleStr = claims.get("role", String.class);
            String custStr = claims.get("customerId", String.class);
            UUID customerId = (custStr != null && !custStr.isBlank()) ? UUID.fromString(custStr) : null;

            return JwtClaims.builder()
                    .jti(claims.getId())
                    .userId(UUID.fromString(claims.getSubject()))
                    .customerId(customerId)
                    .username(claims.get("username", String.class))
                    .role(roleStr != null ? Role.valueOf(roleStr) : Role.CUSTOMER)
                    .tokenType(claims.get("tokenType", String.class))
                    .otpScope(claims.get("otpScope", String.class))
                    .build();
        } catch (JwtException | IllegalArgumentException e) {
            throw BusinessException.unauthorized("Token không hợp lệ hoặc đã hết hạn");
        }
    }

    /**
     * Verifies Step-Up OTP JWT and returns its unique JTI so the consuming service
     * can enforce strict one-time consumption.
     */
    public JwtClaims verifyStepUpToken(String stepUpToken, UUID expectedUserId, String requiredScope) {
        if (stepUpToken == null || stepUpToken.isBlank()) {
            throw new BusinessException("OTP_REQUIRED", 403,
                    "Giao dịch nhạy cảm yêu cầu xác thực OTP 2 lớp (X-Step-Up-Token)");
        }
        JwtClaims claims = parseToken(stepUpToken);
        if (!TOKEN_TYPE_STEP_UP.equals(claims.getTokenType())) {
            throw new BusinessException("INVALID_OTP_TOKEN", 403, "Token xác thực OTP không hợp lệ");
        }
        if (!expectedUserId.equals(claims.getUserId())) {
            throw new BusinessException("INVALID_OTP_TOKEN", 403, "Token OTP không khớp với người thực hiện giao dịch");
        }
        if (requiredScope != null && !"ANY".equals(claims.getOtpScope()) && !requiredScope.equals(claims.getOtpScope())) {
            throw new BusinessException("INVALID_OTP_SCOPE", 403, "Token OTP không đúng phạm vi giao dịch");
        }
        return claims;
    }
}

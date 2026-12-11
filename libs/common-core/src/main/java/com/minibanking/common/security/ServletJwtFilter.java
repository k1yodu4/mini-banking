package com.minibanking.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

public class ServletJwtFilter extends OncePerRequestFilter {
    private final JwtUtil jwtUtil;

    public ServletJwtFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-XSS-Protection", "1; mode=block");

        String ip = extractClientIp(request);
        UserPrincipal principal = null;

        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            if (!token.isEmpty()) {
                try {
                    JwtClaims claims = jwtUtil.parseToken(token);
                    if (JwtUtil.TOKEN_TYPE_ACCESS.equals(claims.getTokenType())) {
                        principal = UserPrincipal.builder()
                                .userId(claims.getUserId())
                                .customerId(claims.getCustomerId())
                                .username(claims.getUsername())
                                .role(claims.getRole())
                                .ipAddress(ip)
                                .build();
                    }
                } catch (Exception ignored) {
                    // Protected endpoints will return 401 via SecurityContext.requireAuthenticated()
                }
            }
        }

        try {
            SecurityContext.set(principal, ip);
            filterChain.doFilter(request, response);
        } finally {
            SecurityContext.clear();
        }
    }

    private String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}

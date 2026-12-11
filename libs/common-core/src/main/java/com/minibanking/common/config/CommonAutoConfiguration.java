package com.minibanking.common.config;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.security.JwtUtil;
import com.minibanking.common.security.ServletJwtFilter;
import com.minibanking.common.web.GlobalExceptionHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@AutoConfiguration
public class CommonAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtUtil jwtUtil(@Value("${app.jwt.secret:MiniBankingSuperSecretKeyForJwtSigning2026SecureLab!}") String secret) {
        return new JwtUtil(secret);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuditClient auditClient(
            @Value("${app.services.audit-url:http://localhost:8085}") String auditUrl,
            @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret) {
        return new AuditClient(auditUrl, internalSecret);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class ServletWebConfiguration {

        @Bean
        public ServletJwtFilter servletJwtFilter(JwtUtil jwtUtil) {
            return new ServletJwtFilter(jwtUtil);
        }

        @Bean
        public GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }
    }
}

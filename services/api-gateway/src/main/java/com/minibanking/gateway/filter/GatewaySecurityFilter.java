package com.minibanking.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Component
public class GatewaySecurityFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String rawUriPath = exchange.getRequest().getURI().getRawPath();
        String decodedPath = exchange.getRequest().getURI().getPath();
        String lowerRaw = rawUriPath != null ? rawUriPath.toLowerCase(Locale.ROOT) : "";

        // Reject path-traversal attempts (e.g. /api/v1/customers/../internal/... or encoded %2e%2e)
        if (lowerRaw.contains("..") || lowerRaw.contains("%2e") || lowerRaw.contains(";")) {
            return forbid(exchange, "Malformed or disallowed request path");
        }

        String normalizedPath = URI.create(decodedPath != null ? decodedPath : "/").normalize().getPath();

        // Block external clients from calling internal service-to-service APIs
        if (normalizedPath.startsWith("/api/v1/internal") || normalizedPath.contains("/internal/")) {
            return forbid(exchange, "Internal endpoint cannot be accessed externally");
        }

        // Block sensitive Actuator endpoints externally (only /actuator/health is allowed)
        if (normalizedPath.startsWith("/actuator") && !normalizedPath.equals("/actuator/health")) {
            return forbid(exchange, "Actuator management endpoint is restricted");
        }

        // Forward verified client IP and strip any spoofed X-Internal-Secret from external requests
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        String clientIp = remoteAddress != null && remoteAddress.getAddress() != null
                ? remoteAddress.getAddress().getHostAddress()
                : "unknown";

        ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> headers.remove("X-Internal-Secret"))
                .header("X-Real-IP", clientIp)
                .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    private Mono<Void> forbid(ServerWebExchange exchange, String message) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes = ("{\"success\":false,\"errorCode\":\"FORBIDDEN\",\"message\":\"" + message + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(bytes);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}

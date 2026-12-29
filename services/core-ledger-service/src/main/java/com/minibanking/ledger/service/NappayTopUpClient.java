package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client tich hop API nap topup Nappay.vn (https://nappay.vn/api/rechargews).
 * Quy tac chu ky MD5 (viet thuong, ghep lien nhau khong ky tu noi):
 * - topup, getstatus: md5(partner_key + partner_id + command + request_id)
 * - getbalance, productlist, feetopup, canceltopup: md5(partner_key + partner_id + command)
 * - callback: md5(partner_key + order_code)
 */
@Service
public class NappayTopUpClient {

    private static final Logger log = LoggerFactory.getLogger(NappayTopUpClient.class);

    public record NappayResult(
            boolean requestAccepted,
            String outerStatus,
            String orderStatus,
            String orderCode,
            String message,
            JsonNode data
    ) {}

    private volatile HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.nappay.endpoint:https://nappay.vn/api/rechargews}")
    private String endpoint;

    @Value("${app.nappay.proxy-url:}")
    private String proxyUrl;

    private HttpClient getHttpClient() {
        HttpClient client = this.httpClient;
        if (client != null) {
            return client;
        }
        synchronized (this) {
            if (this.httpClient != null) {
                return this.httpClient;
            }
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10));
            if (proxyUrl != null && !proxyUrl.isBlank()) {
                try {
                    // Allow Basic auth for HTTPS proxy tunneling in Java 11+ HttpClient
                    System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
                    System.setProperty("jdk.http.auth.proxying.disabledSchemes", "");
                    URI pUri = URI.create(proxyUrl.trim());
                    String host = pUri.getHost();
                    int port = pUri.getPort() > 0 ? pUri.getPort() : 8080;
                    builder.proxy(ProxySelector.of(new InetSocketAddress(host, port)));
                    String userInfo = pUri.getUserInfo();
                    if (userInfo != null && userInfo.contains(":")) {
                        String[] parts = userInfo.split(":", 2);
                        String user = parts[0];
                        char[] pass = parts[1].toCharArray();
                        builder.authenticator(new Authenticator() {
                            @Override
                            protected PasswordAuthentication getPasswordAuthentication() {
                                if (getRequestorType() == RequestorType.PROXY) {
                                    return new PasswordAuthentication(user, pass);
                                }
                                return null;
                            }
                        });
                    }
                    log.info("[NAPPAY] Đang sử dụng HTTP Proxy {}:{}", host, port);
                } catch (Exception e) {
                    log.warn("[NAPPAY] Cấu hình NAPPAY_PROXY_URL không hợp lệ, sẽ gọi trực tiếp: {}", e.getMessage());
                }
            }
            this.httpClient = builder.build();
            return this.httpClient;
        }
    }

    @Value("${app.nappay.partner-id:}")
    private String partnerId;

    @Value("${app.nappay.partner-key:}")
    private String partnerKey;

    @Value("${app.nappay.service-viettel:topupviettel}")
    private String serviceViettel;

    @Value("${app.nappay.service-vinaphone:topupvinaphone}")
    private String serviceVinaphone;

    @Value("${app.nappay.service-mobifone:topupmobifone}")
    private String serviceMobifone;

    @Value("${app.nappay.service-vietnamobile:topupvietnamobile}")
    private String serviceVietnamobile;

    @Value("${app.nappay.service-gmobile:GMOBILE}")
    private String serviceGmobile;

    public boolean isConfigured() {
        return partnerId != null && !partnerId.isBlank() && partnerKey != null && !partnerKey.isBlank();
    }

    public String resolveServiceCode(String carrier) {
        if (carrier == null) return serviceViettel;
        return switch (carrier.trim().toLowerCase()) {
            case "vinaphone", "vina" -> serviceVinaphone;
            case "mobifone", "mobi" -> serviceMobifone;
            case "vietnamobile", "vnm" -> serviceVietnamobile;
            case "gmobile" -> serviceGmobile;
            default -> serviceViettel;
        };
    }

    public NappayResult createTopUp(String requestId, String carrier, BigDecimal amount, String phone) {
        String command = "topup";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        body.put("partner_id", partnerId.trim());
        body.put("request_id", requestId);
        body.put("service_code", resolveServiceCode(carrier));
        body.put("amount", amount.longValue());
        body.put("account_info", Map.of("phone", phone));
        body.put("sign", md5(partnerKey.trim() + partnerId.trim() + command + requestId));
        return post(body);
    }

    public NappayResult getStatus(String requestId, String orderCode) {
        String command = "getstatus";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        body.put("partner_id", partnerId.trim());
        body.put("request_id", requestId);
        body.put("order_code", orderCode);
        body.put("sign", md5(partnerKey.trim() + partnerId.trim() + command + requestId));
        return post(body);
    }

    public NappayResult cancelTopUp(String requestId, String orderCode) {
        String command = "canceltopup";
        // Luu y tu tai lieu Nappay: canceltopup KHONG ghep request_id vao sign
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        body.put("partner_id", partnerId.trim());
        body.put("request_id", requestId);
        body.put("order_code", orderCode);
        body.put("sign", md5(partnerKey.trim() + partnerId.trim() + command));
        return post(body);
    }

    public NappayResult getProductList() {
        String command = "productlist";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        body.put("partner_id", partnerId.trim());
        body.put("sign", md5(partnerKey.trim() + partnerId.trim() + command));
        return post(body);
    }

    public NappayResult getBalance() {
        String command = "getbalance";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", command);
        body.put("partner_id", partnerId.trim());
        body.put("sign", md5(partnerKey.trim() + partnerId.trim() + command));
        return post(body);
    }

    public boolean verifyCallbackSign(String orderCode, String callbackSign) {
        if (!isConfigured() || orderCode == null || callbackSign == null) {
            return false;
        }
        String expected = md5(partnerKey.trim() + orderCode.trim());
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                callbackSign.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
    }

    private NappayResult post(Map<String, Object> payload) {
        if (!isConfigured()) {
            return new NappayResult(false, "not_configured", null, null,
                    "Chưa cấu hình NAPPAY_PARTNER_ID hoặc NAPPAY_PARTNER_KEY trên server.", null);
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint.trim()))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> res = getHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) {
                log.warn("[NAPPAY] HTTP {} body={}", res.statusCode(), res.body());
                return new NappayResult(false, "http_" + res.statusCode(), null, null,
                        "Nappay trả lỗi HTTP " + res.statusCode(), null);
            }

            JsonNode root = objectMapper.readTree(res.body());
            String outerStatus = root.path("status").asText("");
            String message = root.path("message").asText("");
            JsonNode data = root.get("data");
            String orderStatus = data != null && data.isObject() ? data.path("status").asText("") : "";
            String orderCode = data != null && data.isObject() ? data.path("order_code").asText("") : "";
            boolean accepted = "success".equalsIgnoreCase(outerStatus);

            log.info("[NAPPAY] cmd={} outerStatus={} orderStatus={} orderCode={}",
                    payload.get("command"), outerStatus, orderStatus, orderCode);
            return new NappayResult(accepted, outerStatus, orderStatus, orderCode, message, data);
        } catch (Exception e) {
            log.error("[NAPPAY] Error calling command={}: {}", payload.get("command"), e.getMessage());
            return new NappayResult(false, "network_error", null, null,
                    "Không kết nối được Nappay: " + e.getMessage(), null);
        }
    }

    public static String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot compute MD5", e);
        }
    }
}

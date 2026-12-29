package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Adapter goi API nap the dien thoai ben thu 3.
 * - provider=mock (mac dinh khi chua co API key): gia lap nap thanh cong tuc thi de test end-to-end.
 * - provider=http: goi POST JSON toi MOBILE_TOPUP_API_URL kem Bearer MOBILE_TOPUP_API_KEY.
 */
@Service
public class MobileTopUpProviderClient {

    private static final Logger log = LoggerFactory.getLogger(MobileTopUpProviderClient.class);

    public record ProviderTopUpResult(boolean success, String carrierRefCode, String message) {}

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.mobile-topup.provider:mock}")
    private String providerMode;

    @Value("${app.mobile-topup.api-url:}")
    private String apiUrl;

    @Value("${app.mobile-topup.api-key:}")
    private String apiKey;

    public ProviderTopUpResult executeTopUp(String orderCode, String phoneNumber, String carrier, BigDecimal faceValue) {
        if (!"http".equalsIgnoreCase(providerMode) || apiUrl == null || apiUrl.isBlank()) {
            String mockRef = "MOCK-" + System.currentTimeMillis();
            log.info("[MOBILE-TOPUP-PROVIDER] Mock mode -> SUCCESS order={} phone={} carrier={} faceValue={} ref={}",
                    orderCode, phoneNumber, carrier, faceValue, mockRef);
            return new ProviderTopUpResult(true, mockRef, "Nạp thẻ thành công (chế độ mock - chưa gắn API bên thứ 3).");
        }

        try {
            String payload = objectMapper.writeValueAsString(Map.of(
                    "orderCode", orderCode,
                    "phoneNumber", phoneNumber,
                    "carrier", carrier,
                    "amount", faceValue.longValue()
            ));

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl.trim()))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload));

            if (apiKey != null && !apiKey.isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + apiKey.trim());
            }

            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(response.body() != null && !response.body().isBlank() ? response.body() : "{}");
                boolean ok = !root.has("success") || root.path("success").asBoolean(true);
                String ref = root.path("transactionId").asText(
                        root.path("refCode").asText(root.path("data").path("transactionId").asText("API-" + System.currentTimeMillis()))
                );
                String msg = root.path("message").asText(ok ? "Nạp thẻ thành công." : "Nhà cung cấp từ chối giao dịch.");
                return new ProviderTopUpResult(ok, ref, msg);
            }

            log.warn("[MOBILE-TOPUP-PROVIDER] HTTP {} from provider: {}", response.statusCode(), response.body());
            return new ProviderTopUpResult(false, null, "API bên thứ 3 trả lỗi HTTP " + response.statusCode());
        } catch (Exception e) {
            log.error("[MOBILE-TOPUP-PROVIDER] Failed calling provider for order {}: {}", orderCode, e.getMessage());
            return new ProviderTopUpResult(false, null, "Không kết nối được API bên thứ 3: " + e.getMessage());
        }
    }
}

package com.minibanking.ledger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

@Service
public class TelegramNotificationService {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotificationService.class);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();

    @Value("${app.telegram.bot-token:}")
    private String botToken;

    @Value("${app.telegram.chat-id:}")
    private String chatId;

    public void notifyNewMobileTopUpOrder(String orderCode,
                                          String accountNumber,
                                          String accountName,
                                          String phoneNumber,
                                          String carrier,
                                          BigDecimal faceValue,
                                          BigDecimal payableAmount) {
        String text = String.format(
                "📱 ĐƠN NẠP THẺ ĐIỆN THOẠI MỚI\n" +
                "- Mã đơn: %s\n" +
                "- SĐT nạp: %s (%s)\n" +
                "- Mệnh giá: %s VND\n" +
                "- Số tiền thu: %s VND\n" +
                "- TK khách: %s (%s)\n" +
                "Vào trang Admin /admin/mobile-topups để nhận đơn và xử lý.",
                orderCode, phoneNumber, carrier,
                formatVnd(faceValue), formatVnd(payableAmount),
                accountNumber, accountName
        );
        sendMessageSafe(text);
    }

    private void sendMessageSafe(String text) {
        if (botToken == null || botToken.isBlank() || chatId == null || chatId.isBlank()) {
            log.info("[TELEGRAM] (Chưa cấu hình TELEGRAM_BOT_TOKEN/CHAT_ID) {}", text.replace("\n", " | "));
            return;
        }
        try {
            String body = "chat_id=" + URLEncoder.encode(chatId.trim(), StandardCharsets.UTF_8)
                    + "&text=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.telegram.org/bot" + botToken.trim() + "/sendMessage"))
                    .timeout(Duration.ofSeconds(6))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            httpClient.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                    .thenAccept(res -> log.info("[TELEGRAM] Sent notification, status={}", res.statusCode()))
                    .exceptionally(ex -> {
                        log.warn("[TELEGRAM] Failed to send notification: {}", ex.getMessage());
                        return null;
                    });
        } catch (Exception e) {
            log.warn("[TELEGRAM] Exception sending notification: {}", e.getMessage());
        }
    }

    private String formatVnd(BigDecimal amount) {
        return String.format(Locale.US, "%,.0f", amount != null ? amount : BigDecimal.ZERO);
    }
}

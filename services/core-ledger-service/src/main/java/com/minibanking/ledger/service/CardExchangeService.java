package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.CardExchangeOrderRepository;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tich hop API Doi the cao Nappay.vn (https://nappay.vn/chargingws/v2).
 * Dung chung NAPPAY_PARTNER_ID & NAPPAY_PARTNER_KEY.
 * - charging sign: md5(partner_key + code + "charging" + partner_id + request_id + serial + telco)
 * - check sign:    md5(partner_key + "check" + partner_id + request_id)
 * - callback sign: md5(partner_key + code + serial)
 */
@Service
public class CardExchangeService {

    private static final Logger log = LoggerFactory.getLogger(CardExchangeService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record SubmitCardRequest(String accountNumber, String telco, BigDecimal amount, String serial, String code) {}

    private final CardExchangeOrderRepository orderRepository;
    private final AccountRepository accountRepository;
    private final LedgerPostingEngine postingEngine;
    private final AuditClient auditClient;
    private final NappayTopUpClient nappayClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.nappay.charging-endpoint:https://nappay.vn/chargingws/v2}")
    private String chargingEndpoint;

    @Value("${app.nappay.charging-partner-id:}")
    private String partnerId;

    @Value("${app.nappay.charging-partner-key:}")
    private String partnerKey;

    @Value("${app.mobile-topup.provider:mock}")
    private String providerMode;

    public CardExchangeService(CardExchangeOrderRepository orderRepository,
                               AccountRepository accountRepository,
                               LedgerPostingEngine postingEngine,
                               AuditClient auditClient,
                               NappayTopUpClient nappayClient) {
        this.orderRepository = orderRepository;
        this.accountRepository = accountRepository;
        this.postingEngine = postingEngine;
        this.auditClient = auditClient;
        this.nappayClient = nappayClient;
    }

    private boolean isConfigured() {
        return partnerId != null && !partnerId.isBlank() && partnerKey != null && !partnerKey.isBlank();
    }

    public List<CardExchangeOrder> listMyOrders() {
        UserPrincipal p = SecurityContext.requireAuthenticated();
        return orderRepository.findByUserIdOrderByCreatedAtDesc(p.getUserId());
    }

    public Object getFees() {
        if (!isConfigured()) {
            return List.of(
                    Map.of("telco", "VIETTEL", "value", 10000, "fees", 15, "penalty", 50),
                    Map.of("telco", "VIETTEL", "value", 20000, "fees", 15, "penalty", 50),
                    Map.of("telco", "VIETTEL", "value", 50000, "fees", 15, "penalty", 50),
                    Map.of("telco", "VIETTEL", "value", 100000, "fees", 15, "penalty", 50),
                    Map.of("telco", "VINAPHONE", "value", 50000, "fees", 16, "penalty", 50),
                    Map.of("telco", "MOBIFONE", "value", 50000, "fees", 17, "penalty", 50),
                    Map.of("telco", "ZING", "value", 50000, "fees", 18, "penalty", 50),
                    Map.of("telco", "GARENA", "value", 50000, "fees", 18, "penalty", 50)
            );
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(chargingEndpoint + "/getfee?partner_id=" + partnerId.trim()))
                    .timeout(Duration.ofSeconds(15))
                    .GET().build();
            HttpResponse<String> res = nappayClient.getHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            if (res.body() == null || res.body().isBlank()) return List.of();
            return objectMapper.readTree(res.body());
        } catch (Exception e) {
            log.warn("[CARD-EXCHANGE] Failed getfee: {}", e.getMessage());
            return List.of();
        }
    }

    @Transactional
    public CardExchangeOrder submitCard(SubmitCardRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (!isConfigured() && "nappay".equalsIgnoreCase(providerMode)) {
            throw BusinessException.badRequest("NAPPAY_CHARGING_NOT_CONFIGURED",
                    "Chưa cấu hình NAPPAY_CHARGING_PARTNER_ID và NAPPAY_CHARGING_PARTNER_KEY (cần tạo kết nối riêng loại 'Đổi thẻ cào' tại nappay.vn/merchant/list).");
        }
        String telco = cleanTelco(req.telco());
        String serial = cleanAlnum(req.serial());
        String code = cleanAlnum(req.code());
        if (telco.isBlank() || serial.length() < 6 || code.length() < 6 || req.amount() == null || req.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw BusinessException.badRequest("INVALID_CARD_DATA", "Thông tin thẻ (nhà mạng, mệnh giá, seri, mã thẻ) không hợp lệ.");
        }

        Account dest = accountRepository.findByAccountNumber(req.accountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản nhận " + req.accountNumber()));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(dest.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền sử dụng tài khoản này.");
        }

        String requestId = "NAP" + LocalDate.now(VN_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE)
                + ThreadLocalRandom.current().nextInt(100000, 999999);
        BigDecimal declared = req.amount().setScale(4, RoundingMode.HALF_UP);

        CardExchangeOrder order = CardExchangeOrder.builder()
                .requestId(requestId)
                .userId(principal.getUserId())
                .destinationAccountId(dest.getId())
                .destinationAccountNumber(dest.getAccountNumber())
                .telco(telco)
                .serial(serial)
                .code(code)
                .declaredValue(declared)
                .nappayStatus(99)
                .statusLabel("PENDING")
                .credited(false)
                .message("Đang gửi thẻ sang Nappay...")
                .build();
        order = orderRepository.save(order);

        if (!isConfigured()) {
            // Che do mock khi chua dien NAPPAY_PARTNER_ID/KEY
            BigDecimal net = declared.multiply(new BigDecimal("0.85")).setScale(0, RoundingMode.HALF_UP).setScale(4, RoundingMode.HALF_UP);
            applyCardResult(order, 1, declared, net, System.currentTimeMillis(), "VALID_CARD (Chế độ mock)");
            return orderRepository.save(order);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", "charging");
        body.put("partner_id", partnerId.trim());
        body.put("request_id", requestId);
        body.put("telco", telco);
        body.put("amount", declared.longValue());
        body.put("serial", serial);
        body.put("code", code);
        body.put("sign", NappayTopUpClient.md5(partnerKey.trim() + code + "charging" + partnerId.trim() + requestId + serial + telco));

        JsonNode res = postJson(body);
        if (res != null) {
            int st = res.path("status").asInt(99);
            String msg = res.path("message").asText("");
            Long transId = res.hasNonNull("trans_id") ? res.get("trans_id").asLong() : null;
            BigDecimal val = res.hasNonNull("value") ? res.get("value").decimalValue() : null;
            BigDecimal amt = res.hasNonNull("amount") ? res.get("amount").decimalValue() : BigDecimal.ZERO;
            applyCardResult(order, st, val, amt, transId, msg);
            order = orderRepository.save(order);
        }
        return order;
    }

    @Transactional
    public CardExchangeOrder checkOrder(String requestId) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        CardExchangeOrder order = orderRepository.findByRequestIdForUpdate(requestId.trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy giao dịch đổi thẻ " + requestId));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(order.getUserId())) {
            throw BusinessException.forbidden("Không có quyền xem giao dịch này.");
        }
        if (!isConfigured() || order.isCredited()) {
            return order;
        }
        fetchAndApplyCheck(order);
        return orderRepository.save(order);
    }

    @Transactional
    public void handleCallback(String requestId, String code, String serial, String callbackSign) {
        if (!isConfigured()) return;
        String cleanCode = cleanAlnum(code);
        String cleanSerial = cleanAlnum(serial);
        String expected = NappayTopUpClient.md5(partnerKey.trim() + cleanCode + cleanSerial);
        if (callbackSign == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                callbackSign.trim().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            throw BusinessException.unauthorized("Chữ ký callback đổi thẻ không hợp lệ.");
        }
        Optional<CardExchangeOrder> opt = orderRepository.findByRequestIdForUpdate(requestId.trim());
        if (opt.isEmpty()) return;
        CardExchangeOrder order = opt.get();
        if (order.isCredited() || "FAILED".equals(order.getStatusLabel())) return;

        // Theo tai lieu Nappay: LUON goi check de xac nhan status, value, amount truoc khi cong tien
        fetchAndApplyCheck(order);
        orderRepository.save(order);
    }

    private void fetchAndApplyCheck(CardExchangeOrder order) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", "check");
        body.put("partner_id", partnerId.trim());
        body.put("request_id", order.getRequestId());
        body.put("sign", NappayTopUpClient.md5(partnerKey.trim() + "check" + partnerId.trim() + order.getRequestId()));

        JsonNode res = postJson(body);
        if (res != null) {
            int st = res.path("status").asInt(99);
            String msg = res.path("message").asText("");
            Long transId = res.hasNonNull("trans_id") ? res.get("trans_id").asLong() : order.getNappayTransId();
            BigDecimal val = res.hasNonNull("value") ? res.get("value").decimalValue() : null;
            BigDecimal amt = res.hasNonNull("amount") ? res.get("amount").decimalValue() : BigDecimal.ZERO;
            applyCardResult(order, st, val, amt, transId, msg);
        }
    }

    private void applyCardResult(CardExchangeOrder order, int status, BigDecimal realValue, BigDecimal amount, Long transId, String msg) {
        order.setNappayStatus(status);
        order.setNappayTransId(transId);
        order.setMessage(msg);
        if (realValue != null) order.setRealValue(realValue.setScale(4, RoundingMode.HALF_UP));

        if (status == 99) {
            order.setStatusLabel("PENDING");
            return;
        }
        if ((status == 1 || status == 2) && amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
            order.setStatusLabel(status == 1 ? "SUCCESS" : "WRONG_VALUE");
            order.setReceivedAmount(amount.setScale(4, RoundingMode.HALF_UP));
            if (!order.isCredited()) {
                Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                        .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));
                String desc = "Đổi thẻ " + order.getTelco() + " " + order.getRequestId()
                        + (status == 2 ? " (sai mệnh giá)" : "");
                LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                        TransactionType.CARD_EXCHANGE,
                        cashVault.getId(),
                        order.getDestinationAccountId(),
                        order.getReceivedAmount(),
                        desc,
                        "CARD-EX-" + order.getRequestId(),
                        "NAPPAY_CHARGING",
                        null,
                        List.of(
                                PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                        .amount(order.getReceivedAmount()).description(desc).build(),
                                PostingLeg.builder().accountId(order.getDestinationAccountId()).entryType(EntryType.CREDIT)
                                        .amount(order.getReceivedAmount()).description(desc).build()
                        )
                );
                order.setCredited(true);
                order.setCreditTransactionId(posted.transaction().getId());
                auditClient.logAction("CARD_EXCHANGE_CREDITED", "CARD_EXCHANGE", order.getRequestId(),
                        null, Map.of("status", status, "amount", order.getReceivedAmount()), desc);
            }
        } else {
            order.setStatusLabel("FAILED");
            order.setReceivedAmount(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        }
    }

    private JsonNode postJson(Map<String, Object> payload) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(chargingEndpoint.trim()))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> res = nappayClient.getHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            return objectMapper.readTree(res.body());
        } catch (Exception e) {
            log.error("[CARD-EXCHANGE] Error calling Nappay: {}", e.getMessage());
            return null;
        }
    }

    private static String cleanTelco(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String cleanAlnum(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9]", "");
    }
}

package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.CardPurchaseOrderRepository;
import com.minibanking.ledger.repository.TransactionRepository;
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
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tich hop API Mua ma the Nappay.vn (https://nappay.vn/api/cardws).
 * Dung chung NAPPAY_PARTNER_ID & NAPPAY_PARTNER_KEY.
 * sign = md5(partner_key + partner_id + command + request_id)
 */
@Service
public class CardPurchaseService {

    private static final Logger log = LoggerFactory.getLogger(CardPurchaseService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record BuyCardRequest(String accountNumber, String serviceCode, BigDecimal value, int qty) {}

    private final CardPurchaseOrderRepository orderRepository;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerPostingEngine postingEngine;
    private final AuditClient auditClient;
    private final NappayTopUpClient nappayClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.nappay.card-endpoint:https://nappay.vn/api/cardws}")
    private String cardEndpoint;

    @Value("${app.nappay.card-partner-id:}")
    private String partnerId;

    @Value("${app.nappay.card-partner-key:}")
    private String partnerKey;

    @Value("${app.mobile-topup.provider:mock}")
    private String providerMode;

    @Value("${app.nappay.wallet-number:}")
    private String walletNumber;

    public CardPurchaseService(CardPurchaseOrderRepository orderRepository,
                               AccountRepository accountRepository,
                               TransactionRepository transactionRepository,
                               LedgerPostingEngine postingEngine,
                               AuditClient auditClient,
                               NappayTopUpClient nappayClient) {
        this.orderRepository = orderRepository;
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.postingEngine = postingEngine;
        this.auditClient = auditClient;
        this.nappayClient = nappayClient;
    }

    private boolean isConfigured() {
        return partnerId != null && !partnerId.isBlank() && partnerKey != null && !partnerKey.isBlank();
    }

    public List<CardPurchaseOrder> listMyOrders() {
        UserPrincipal p = SecurityContext.requireAuthenticated();
        return orderRepository.findByUserIdOrderByCreatedAtDesc(p.getUserId());
    }

    public Object getProducts() {
        if (!isConfigured()) {
            return List.of(
                    Map.of("name", "Thẻ Viettel", "service_code", "VIETTEL",
                            "cardvalue", List.of(
                                    Map.of("value", 10000, "discount", 2),
                                    Map.of("value", 20000, "discount", 2),
                                    Map.of("value", 50000, "discount", 2),
                                    Map.of("value", 100000, "discount", 2),
                                    Map.of("value", 200000, "discount", 2),
                                    Map.of("value", 500000, "discount", 2)
                            )),
                    Map.of("name", "Thẻ Vinaphone", "service_code", "VINAPHONE",
                            "cardvalue", List.of(
                                    Map.of("value", 20000, "discount", 3),
                                    Map.of("value", 50000, "discount", 3),
                                    Map.of("value", 100000, "discount", 3),
                                    Map.of("value", 200000, "discount", 3)
                            )),
                    Map.of("name", "Thẻ MobiFone", "service_code", "MOBIFONE",
                            "cardvalue", List.of(
                                    Map.of("value", 20000, "discount", 3),
                                    Map.of("value", 50000, "discount", 3),
                                    Map.of("value", 100000, "discount", 3)
                            )),
                    Map.of("name", "Thẻ Garena", "service_code", "GARENA",
                            "cardvalue", List.of(
                                    Map.of("value", 50000, "discount", 3),
                                    Map.of("value", 100000, "discount", 3),
                                    Map.of("value", 200000, "discount", 3)
                            ))
            );
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(cardEndpoint + "/products?partner_id=" + partnerId.trim()))
                    .timeout(Duration.ofSeconds(15))
                    .GET().build();
            HttpResponse<String> res = nappayClient.getHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            return objectMapper.readTree(res.body());
        } catch (Exception e) {
            log.warn("[CARD-BUY] Failed getProducts: {}", e.getMessage());
            return List.of();
        }
    }

    @Transactional
    public CardPurchaseOrder buyCard(String idempotencyKey, BuyCardRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu Idempotency-Key.");
        }
        Optional<CardPurchaseOrder> existing = orderRepository.findByIdempotencyKey(idempotencyKey.trim());
        if (existing.isPresent()) return existing.get();

        if (!isConfigured() && "nappay".equalsIgnoreCase(providerMode)) {
            throw BusinessException.badRequest("NAPPAY_CARD_NOT_CONFIGURED",
                    "Chưa cấu hình NAPPAY_CARD_PARTNER_ID và NAPPAY_CARD_PARTNER_KEY (cần tạo kết nối riêng loại 'Mua thẻ cào' tại nappay.vn/merchant/list).");
        }

        if (req.qty() < 1 || req.qty() > 20) {
            throw BusinessException.badRequest("INVALID_QTY", "Số lượng thẻ phải từ 1 đến 20.");
        }
        if (req.value() == null || req.value().compareTo(BigDecimal.ZERO) <= 0) {
            throw BusinessException.badRequest("INVALID_VALUE", "Mệnh giá không hợp lệ.");
        }

        Account source = accountRepository.findByAccountNumber(req.accountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản " + req.accountNumber()));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(source.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền sử dụng tài khoản này.");
        }
        Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));

        BigDecimal unitValue = req.value().setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalAmount = unitValue.multiply(BigDecimal.valueOf(req.qty())).setScale(4, RoundingMode.HALF_UP);
        String requestId = "CARD" + LocalDate.now(VN_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE)
                + ThreadLocalRandom.current().nextInt(100000, 999999);
        String serviceCode = req.serviceCode().trim();
        String desc = "Mua " + req.qty() + " thẻ " + serviceCode + " " + unitValue.longValue() + "đ - " + requestId;

        LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                TransactionType.CARD_PURCHASE,
                source.getId(),
                cashVault.getId(),
                totalAmount,
                desc,
                "CARD-BUY-" + idempotencyKey.trim(),
                principal.getUsername(),
                null,
                List.of(
                        PostingLeg.builder().accountId(source.getId()).entryType(EntryType.DEBIT)
                                .amount(totalAmount).description(desc).build(),
                        PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.CREDIT)
                                .amount(totalAmount).description(desc).build()
                )
        );

        CardPurchaseOrder order = CardPurchaseOrder.builder()
                .requestId(requestId)
                .idempotencyKey(idempotencyKey.trim())
                .userId(principal.getUserId())
                .sourceAccountId(source.getId())
                .sourceAccountNumber(source.getAccountNumber())
                .serviceCode(serviceCode)
                .cardValue(unitValue)
                .qty(req.qty())
                .totalAmount(totalAmount)
                .status("PROCESSING")
                .debitTransactionId(posted.transaction().getId())
                .refunded(false)
                .build();
        order = orderRepository.save(order);

        if (!isConfigured()) {
            // Che do mock
            List<Map<String, String>> cards = new ArrayList<>();
            for (int i = 0; i < req.qty(); i++) {
                cards.add(Map.of(
                        "name", "Thẻ " + serviceCode + " " + String.format("%,d", unitValue.longValue()),
                        "serial", "1000" + ThreadLocalRandom.current().nextInt(10000000, 99999999),
                        "code", String.valueOf(ThreadLocalRandom.current().nextLong(100000000000L, 999999999999L)),
                        "expired", "2028-12-31"
                ));
            }
            try {
                order.setCardsJson(objectMapper.writeValueAsString(cards));
            } catch (Exception ignored) {}
            order.setNappayOrderCode("MOCK-" + requestId);
            order.setStatus("SUCCESS");
            order.setMessage("Mua thẻ thành công (chế độ mock).");
            return orderRepository.save(order);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", "buycard");
        body.put("partner_id", partnerId.trim());
        body.put("request_id", requestId);
        body.put("service_code", serviceCode);
        body.put("value", unitValue.longValue());
        body.put("qty", req.qty());
        body.put("wallet_number", walletNumber != null ? walletNumber.trim() : "");
        body.put("sign", NappayTopUpClient.md5(partnerKey.trim() + partnerId.trim() + "buycard" + requestId));

        JsonNode res = postJson(body);
        applyBuyOrRedownloadResult(order, res, true);
        return orderRepository.save(order);
    }

    @Transactional
    public CardPurchaseOrder redownload(String requestId) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        CardPurchaseOrder order = orderRepository.findByRequestIdForUpdate(requestId.trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn mua thẻ " + requestId));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(order.getUserId())) {
            throw BusinessException.forbidden("Không có quyền xem đơn này.");
        }
        if (!isConfigured() || "SUCCESS".equals(order.getStatus())) {
            return order;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command", "redownload");
        body.put("partner_id", partnerId.trim());
        body.put("request_id", order.getRequestId());
        body.put("sign", NappayTopUpClient.md5(partnerKey.trim() + partnerId.trim() + "redownload" + order.getRequestId()));

        JsonNode res = postJson(body);
        applyBuyOrRedownloadResult(order, res, false);
        return orderRepository.save(order);
    }

    private void applyBuyOrRedownloadResult(CardPurchaseOrder order, JsonNode res, boolean isBuy) {
        if (res == null) {
            order.setStatus("PROCESSING");
            order.setMessage("Mất kết nối Nappay. Vui lòng bấm Tải lại thẻ (redownload), không mua lại.");
            return;
        }
        int status = res.path("status").asInt(0);
        String msg = res.path("message").asText("");
        order.setMessage(msg);

        if (status == 1) {
            JsonNode data = res.path("data");
            order.setNappayOrderCode(data.path("order_code").asText(""));
            order.setCardsJson(data.path("cards").toString());
            order.setStatus("SUCCESS");
            auditClient.logAction("CARD_PURCHASE_SUCCESS", "CARD_PURCHASE", order.getRequestId(),
                    null, Map.of("orderCode", order.getNappayOrderCode(), "total", order.getTotalAmount()), "Mua mã thẻ thành công");
        } else if (status == 2 || status == 107 || status == 128 || status == 130 || status == 120) {
            // Chua ro ket qua -> giu PROCESSING de goi redownload voi request_id cu
            order.setStatus("PROCESSING");
            order.setMessage("Đang chờ mã thẻ từ Nappay (mã " + status + "): " + msg);
        } else {
            // Loi ro rang -> hoan tien 1 lan
            if (isBuy || status == 3) {
                refundOnce(order, "Hoàn tiền mua thẻ thất bại (" + status + "): " + msg);
                order.setStatus("FAILED");
            }
        }
    }

    private void refundOnce(CardPurchaseOrder order, String reason) {
        if (order.isRefunded()) return;
        Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));
        LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                TransactionType.CARD_PURCHASE_REFUND,
                cashVault.getId(),
                order.getSourceAccountId(),
                order.getTotalAmount(),
                reason,
                "CARD-BUY-REFUND-" + order.getRequestId(),
                "NAPPAY_CARDWS",
                order.getDebitTransactionId(),
                List.of(
                        PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                .amount(order.getTotalAmount()).description(reason).build(),
                        PostingLeg.builder().accountId(order.getSourceAccountId()).entryType(EntryType.CREDIT)
                                .amount(order.getTotalAmount()).description(reason).build()
                ),
                true
        );
        order.setRefunded(true);
        order.setRefundTransactionId(posted.transaction().getId());
        if (order.getDebitTransactionId() != null) {
            transactionRepository.findById(order.getDebitTransactionId()).ifPresent(debitTx -> {
                debitTx.setStatus(TransactionStatus.FAILED);
                transactionRepository.save(debitTx);
            });
        }
    }

    private JsonNode postJson(Map<String, Object> payload) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(cardEndpoint.trim()))
                    .timeout(Duration.ofSeconds(90))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> res = nappayClient.getHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            return objectMapper.readTree(res.body());
        } catch (Exception e) {
            log.error("[CARD-BUY] Error calling Nappay: {}", e.getMessage());
            return null;
        }
    }
}

package com.minibanking.ledger.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.dto.TopUpDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.TopUpOrderRepository;
import com.minibanking.ledger.repository.TopUpUnmatchedEventRepository;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class TopUpService {

    private static final Logger log = LoggerFactory.getLogger(TopUpService.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final TopUpOrderRepository orderRepository;
    private final TopUpUnmatchedEventRepository unmatchedRepository;
    private final AccountRepository accountRepository;
    private final LedgerPostingEngine postingEngine;
    private final TopUpNotificationService notificationService;
    private final AuditClient auditClient;

    @Value("${app.topup.min-amount:10000}")
    private BigDecimal minAmount;

    @Value("${app.topup.max-amount:50000000}")
    private BigDecimal maxAmount;

    @Value("${app.topup.daily-limit:100000000}")
    private BigDecimal dailyLimit;

    @Value("${app.topup.expiry-minutes:15}")
    private int expiryMinutes;

    @Value("${app.topup.webhook-secret:MiniBankingTopUpWebhookSecret2026!}")
    private String webhookSecret;

    @Value("${app.topup.sepay-api-key:}")
    private String sePayApiKey;

    @Value("${app.topup.bank-bin:970422}")
    private String bankBin;

    @Value("${app.topup.bank-name:MB Bank}")
    private String bankName;

    @Value("${app.topup.merchant-account:190200000000}")
    private String merchantAccount;

    @Value("${app.topup.merchant-name:MINI BANKING}")
    private String merchantName;

    public TopUpService(TopUpOrderRepository orderRepository,
                        TopUpUnmatchedEventRepository unmatchedRepository,
                        AccountRepository accountRepository,
                        LedgerPostingEngine postingEngine,
                        TopUpNotificationService notificationService,
                        AuditClient auditClient) {
        this.orderRepository = orderRepository;
        this.unmatchedRepository = unmatchedRepository;
        this.accountRepository = accountRepository;
        this.postingEngine = postingEngine;
        this.notificationService = notificationService;
        this.auditClient = auditClient;
    }

    public TopUpConfigResponse getConfig() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        BigDecimal used = getDailyUsed(principal.getUserId());
        BigDecimal remaining = dailyLimit.subtract(used).max(BigDecimal.ZERO);
        return new TopUpConfigResponse(
                minAmount, maxAmount, dailyLimit, used, remaining,
                expiryMinutes, bankName, merchantAccount, merchantName
        );
    }

    @Transactional
    public TopUpOrderResponse createOrder(CreateTopUpRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        BigDecimal amount = req.amount().setScale(4, RoundingMode.HALF_UP);

        if (amount.compareTo(minAmount) < 0) {
            throw BusinessException.badRequest("TOPUP_BELOW_MIN",
                    "Số tiền nạp tối thiểu là " + formatVnd(minAmount) + " VND.");
        }
        if (amount.compareTo(maxAmount) > 0) {
            throw BusinessException.badRequest("TOPUP_ABOVE_MAX",
                    "Số tiền nạp tối đa mỗi lần là " + formatVnd(maxAmount) + " VND.");
        }

        BigDecimal dailyUsed = getDailyUsed(principal.getUserId());
        if (dailyUsed.add(amount).compareTo(dailyLimit) > 0) {
            BigDecimal remaining = dailyLimit.subtract(dailyUsed).max(BigDecimal.ZERO);
            throw BusinessException.badRequest("TOPUP_DAILY_LIMIT_EXCEEDED",
                    "Vượt hạn mức nạp trong ngày (" + formatVnd(dailyLimit) + " VND). Hạn mức còn lại hôm nay: " + formatVnd(remaining) + " VND.");
        }

        Account account = accountRepository.findByAccountNumber(req.accountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản nhận " + req.accountNumber()));

        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(account.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền nạp tiền vào tài khoản này.");
        }
        if (account.getAccountType() != AccountType.PAYMENT) {
            throw BusinessException.badRequest("INVALID_ACCOUNT_TYPE", "Chỉ hỗ trợ nạp tiền vào tài khoản thanh toán.");
        }
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw BusinessException.badRequest("ACCOUNT_NOT_ACTIVE", "Tài khoản đang ở trạng thái " + account.getStatus() + ", không thể nạp tiền.");
        }

        String orderCode = generateOrderCode();
        String qrUrl = buildVietQrUrl(amount, orderCode);
        Instant expiresAt = Instant.now().plus(expiryMinutes, ChronoUnit.MINUTES);
        String email = (req.customerEmail() != null && !req.customerEmail().isBlank())
                ? req.customerEmail().trim()
                : null;

        TopUpOrder order = TopUpOrder.builder()
                .orderCode(orderCode)
                .userId(principal.getUserId())
                .customerId(account.getCustomerId())
                .customerEmail(email)
                .destinationAccountId(account.getId())
                .destinationAccountNumber(account.getAccountNumber())
                .amount(amount)
                .status(TopUpStatus.PENDING_PAYMENT)
                .transferContent(orderCode)
                .qrImageUrl(qrUrl)
                .bankName(bankName)
                .merchantAccount(merchantAccount)
                .merchantName(merchantName)
                .expiresAt(expiresAt)
                .build();
        order = orderRepository.save(order);

        auditClient.logAction("TOPUP_ORDER_CREATED", "TOPUP_ORDER", order.getOrderCode(), null,
                Map.of("orderCode", order.getOrderCode(), "account", account.getAccountNumber(), "amount", amount),
                "Tạo lệnh nạp tiền " + order.getOrderCode() + " số tiền " + formatVnd(amount) + " VND");

        return toResponse(order);
    }

    public List<TopUpOrderResponse> listMyOrders() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        return orderRepository.findByUserIdOrderByCreatedAtDesc(principal.getUserId())
                .stream().map(this::toResponse).toList();
    }

    public TopUpOrderResponse getOrderByCode(String orderCode) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        TopUpOrder order = orderRepository.findByOrderCode(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy lệnh nạp " + orderCode));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(order.getUserId())) {
            throw BusinessException.forbidden("Không có quyền xem lệnh nạp này.");
        }
        return toResponse(order);
    }

    /**
     * Webhook tu cong thanh toan.
     * - Kiem tra chu ky HMAC-SHA256 (X-Webhook-Signature).
     * - Chong webhook lap (idempotency qua webhookEventId va trang thai SUCCESS).
     * - Trong cung 1 transaction DB: doi lenh sang SUCCESS va ghi but toan cong vi.
     * - Xu ly ngoai le: sai noi dung -> top_up_unmatched_events; sai so tien -> MANUAL_REVIEW;
     *   tien ve sau khi het han -> LATE_PAYMENT.
     */
    @Transactional
    public WebhookProcessResult handleWebhook(TopUpWebhookRequest req, String signature) {
        String eventId = req.webhookEventId().trim();
        String orderCode = req.orderCode() != null ? req.orderCode().trim().toUpperCase() : "";
        BigDecimal receivedAmount = req.amount().setScale(4, RoundingMode.HALF_UP);
        String paymentRef = req.paymentReference() != null ? req.paymentReference().trim() : ("GW-" + System.currentTimeMillis());

        String canonicalPayload = buildCanonicalPayload(eventId, orderCode, receivedAmount, paymentRef);
        if (!verifySignature(canonicalPayload, signature)) {
            throw BusinessException.unauthorized("Chữ ký webhook không hợp lệ.");
        }

        // 1. Chong webhook lap (Idempotency)
        if (orderRepository.existsByWebhookEventId(eventId) || unmatchedRepository.existsByWebhookEventId(eventId)) {
            return new WebhookProcessResult(true, true, "DUPLICATE", orderCode,
                    "Webhook đã được xử lý trước đó (bỏ qua cộng lặp).", null);
        }

        // 2. Sai noi dung / khong tim thay ma lenh -> dua vao hang cho khop tay
        Optional<TopUpOrder> optOrder = orderCode.isBlank()
                ? Optional.empty()
                : orderRepository.findByOrderCodeForUpdate(orderCode);

        if (optOrder.isEmpty()) {
            TopUpUnmatchedEvent unmatched = TopUpUnmatchedEvent.builder()
                    .webhookEventId(eventId)
                    .paymentReference(paymentRef)
                    .transferContent(req.transferContent() != null && !req.transferContent().isBlank() ? req.transferContent() : orderCode)
                    .amount(receivedAmount)
                    .status("PENDING_REVIEW")
                    .reason("Không tìm thấy mã lệnh nạp hợp lệ trong nội dung chuyển khoản")
                    .build();
            unmatchedRepository.save(unmatched);
            log.warn("[TOPUP-WEBHOOK] Unmatched event {} content='{}' amount={}", eventId, unmatched.getTransferContent(), receivedAmount);
            return new WebhookProcessResult(true, false, "MANUAL_REVIEW", orderCode,
                    "Không tìm thấy mã lệnh nạp tương ứng. Đã đưa vào hàng chờ khớp tay.", null);
        }

        TopUpOrder order = optOrder.get();

        // 3. Lenh da SUCCESS -> webhook lap, tra 200 OK va KHONG cong lai
        if (order.getStatus() == TopUpStatus.SUCCESS) {
            return new WebhookProcessResult(true, true, "SUCCESS", order.getOrderCode(),
                    "Lệnh nạp đã thành công trước đó. Không cộng lặp.", order.getTransactionId());
        }

        Instant now = Instant.now();
        order.setWebhookEventId(eventId);
        order.setPaymentReference(paymentRef);
        order.setReceivedAmount(receivedAmount);
        order.setPaidAt(now);

        // 4. Tien ve sau khi lenh da het han -> van ghi nhan de admin chon cong vi hoac hoan tien
        if (order.getStatus() == TopUpStatus.EXPIRED || now.isAfter(order.getExpiresAt())) {
            order.setStatus(TopUpStatus.LATE_PAYMENT);
            order.setFailureReason("Tiền về sau khi lệnh đã hết hạn. Chờ xử lý cộng ví hoặc hoàn tiền.");
            orderRepository.save(order);
            notificationService.sendTopUpExceptionEmail(order.getCustomerEmail(), order.getOrderCode(),
                    "LATE_PAYMENT", order.getFailureReason());
            return new WebhookProcessResult(true, false, "LATE_PAYMENT", order.getOrderCode(),
                    "Đã ghi nhận tiền về sau khi lệnh hết hạn. Chờ admin duyệt cộng ví hoặc hoàn tiền.", null);
        }

        // 5. Chuyen sai so tien -> dua vao hang cho khop tay
        if (receivedAmount.compareTo(order.getAmount()) != 0) {
            order.setStatus(TopUpStatus.MANUAL_REVIEW);
            order.setFailureReason("Số tiền nhận được (" + formatVnd(receivedAmount) + " VND) không khớp số tiền lệnh (" + formatVnd(order.getAmount()) + " VND).");
            orderRepository.save(order);
            notificationService.sendTopUpExceptionEmail(order.getCustomerEmail(), order.getOrderCode(),
                    "MANUAL_REVIEW", order.getFailureReason());
            return new WebhookProcessResult(true, false, "MANUAL_REVIEW", order.getOrderCode(),
                    order.getFailureReason(), null);
        }

        // 6. TRONG CUNG 1 TRANSACTION DB: doi lenh sang SUCCESS va ghi but toan cong vi
        Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));
        String desc = "Nạp tiền web " + order.getOrderCode() + " (Ref: " + paymentRef + ")";

        LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                TransactionType.TOP_UP,
                cashVault.getId(),
                order.getDestinationAccountId(),
                order.getAmount(),
                desc,
                "TOPUP-" + order.getOrderCode(),
                "PAYMENT_GATEWAY_WEBHOOK",
                null,
                List.of(
                        PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                .amount(order.getAmount()).description(desc).build(),
                        PostingLeg.builder().accountId(order.getDestinationAccountId()).entryType(EntryType.CREDIT)
                                .amount(order.getAmount()).description(desc).build()
                )
        );

        order.setStatus(TopUpStatus.SUCCESS);
        order.setTransactionId(posted.transaction().getId());
        order.setFailureReason(null);
        orderRepository.save(order);

        auditClient.logExplicit("PAYMENT_GATEWAY", "SYSTEM", "webhook", "TOPUP_SUCCESS", "TOPUP_ORDER",
                order.getOrderCode(), Map.of("status", "PENDING_PAYMENT"),
                Map.of("status", "SUCCESS", "amount", order.getAmount(), "txId", posted.transaction().getId()),
                "SUCCESS", desc);

        notificationService.sendTopUpSuccessEmail(order.getCustomerEmail(), order.getOrderCode(),
                order.getDestinationAccountNumber(), order.getAmount(), posted.transaction().getReferenceCode());

        return new WebhookProcessResult(true, false, "SUCCESS", order.getOrderCode(),
                "Nạp tiền thành công! Đã cộng " + formatVnd(order.getAmount()) + " VND vào ví.",
                posted.transaction().getId());
    }

    /**
     * Adapter nhan Webhook tu SePay (Authorization: Apikey <SEPAY_API_KEY>).
     * Tu dong bo qua giao dich tien ra ("out"), tach ma lenh MBT... tu content/code
     * va chuyen tiep vao handleWebhook() de dung chung toan bo idempotency + atomic DB transaction.
     */
    @Transactional
    public WebhookProcessResult handleSePayWebhook(SePayWebhookRequest req, String authHeader) {
        if (sePayApiKey == null || sePayApiKey.isBlank()) {
            throw BusinessException.badRequest("SEPAY_NOT_CONFIGURED",
                    "Chưa cấu hình biến môi trường SEPAY_API_KEY trên server.");
        }

        String expectedHeader = "Apikey " + sePayApiKey.trim();
        if (authHeader == null || !MessageDigest.isEqual(
                expectedHeader.getBytes(StandardCharsets.UTF_8),
                authHeader.trim().getBytes(StandardCharsets.UTF_8))) {
            throw BusinessException.unauthorized("SePay API Key không hợp lệ.");
        }

        // Chi xu ly giao dich tien vao ("in")
        if (req.transferType() != null && !"in".equalsIgnoreCase(req.transferType().trim())) {
            return new WebhookProcessResult(true, false, "IGNORED_OUTGOING", "",
                    "Bỏ qua giao dịch tiền ra từ SePay.", null);
        }

        if (req.transferAmount() == null || req.transferAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw BusinessException.badRequest("INVALID_AMOUNT", "Số tiền transferAmount từ SePay không hợp lệ.");
        }

        String eventId = "SEPAY-" + (req.id() != null ? req.id() : System.currentTimeMillis());
        String rawContent = ((req.code() != null ? req.code() + " " : "")
                + (req.content() != null ? req.content() : "")
                + (req.description() != null ? " " + req.description() : "")).trim();
        String extractedOrderCode = extractOrderCode(rawContent);
        String paymentRef = (req.referenceCode() != null && !req.referenceCode().isBlank())
                ? req.referenceCode().trim()
                : eventId;

        BigDecimal scaledAmount = req.transferAmount().setScale(4, RoundingMode.HALF_UP);
        String canonical = buildCanonicalPayload(eventId, extractedOrderCode, scaledAmount, paymentRef);
        String internalSignature = computeHmacSha256(canonical);

        return handleWebhook(
                new TopUpWebhookRequest(eventId, extractedOrderCode, rawContent, scaledAmount, paymentRef),
                internalSignature
        );
    }

    private String extractOrderCode(String text) {
        if (text == null || text.isBlank()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(MBT\\d{14})", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(text);
        return m.find() ? m.group(1).toUpperCase() : "";
    }

    /**
     * Endpoint mo phong thanh toan cho moi truong Lab (ky HMAC that va goi handleWebhook).
     */
    @Transactional
    public WebhookProcessResult simulateWebhook(String orderCode, SimulateWebhookRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        TopUpOrder order = orderRepository.findByOrderCode(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy lệnh nạp " + orderCode));
        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN && !principal.getUserId().equals(order.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền thao tác lệnh nạp này.");
        }

        String scenario = (req != null && req.scenario() != null) ? req.scenario().toUpperCase() : "SUCCESS";
        String eventId;
        String targetCode = order.getOrderCode();
        BigDecimal amount = order.getAmount();
        String content = order.getOrderCode();
        String paymentRef = "SIM-" + System.currentTimeMillis();

        switch (scenario) {
            case "WRONG_AMOUNT" -> {
                eventId = "EVT-WAMT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                amount = (req != null && req.overrideAmount() != null)
                        ? req.overrideAmount()
                        : order.getAmount().subtract(BigDecimal.valueOf(1000)).max(BigDecimal.valueOf(1000));
            }
            case "WRONG_CONTENT" -> {
                eventId = "EVT-WCNT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                targetCode = "UNKNOWN_" + System.currentTimeMillis() % 10000;
                content = (req != null && req.overrideContent() != null && !req.overrideContent().isBlank())
                        ? req.overrideContent()
                        : "NAP TIEN SAI NOI DUNG";
            }
            case "DUPLICATE" -> {
                if (order.getWebhookEventId() != null) {
                    eventId = order.getWebhookEventId();
                } else {
                    eventId = "EVT-DUP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                }
            }
            case "LATE_PAYMENT" -> {
                order.setStatus(TopUpStatus.EXPIRED);
                order.setExpiresAt(Instant.now().minus(5, ChronoUnit.MINUTES));
                order.setFailureReason("Mô phỏng quá hạn trước khi tiền về");
                orderRepository.save(order);
                eventId = "EVT-LATE-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            }
            default -> eventId = "EVT-OK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        }

        BigDecimal scaledAmount = amount.setScale(4, RoundingMode.HALF_UP);
        String canonical = buildCanonicalPayload(eventId, targetCode, scaledAmount, paymentRef);
        String signature = computeHmacSha256(canonical);

        return handleWebhook(new TopUpWebhookRequest(eventId, targetCode, content, scaledAmount, paymentRef), signature);
    }

    /**
     * Job dinh ky: Tu dong tra cuu cong thanh toan doi voi lenh PENDING_PAYMENT qua han.
     * Neu khong co giao dich tu cong -> chuyen sang EXPIRED.
     */
    @Scheduled(fixedDelayString = "${app.topup.reconcile-interval-ms:60000}")
    @Transactional
    public int expireStaleOrders() {
        List<TopUpOrder> stale = orderRepository.findByStatusAndExpiresAtBefore(TopUpStatus.PENDING_PAYMENT, Instant.now());
        int count = 0;
        for (TopUpOrder order : stale) {
            order.setStatus(TopUpStatus.EXPIRED);
            order.setFailureReason("Quá hạn thanh toán và không nhận được webhook từ cổng thanh toán.");
            orderRepository.save(order);
            notificationService.sendTopUpExceptionEmail(order.getCustomerEmail(), order.getOrderCode(),
                    "EXPIRED", order.getFailureReason());
            count++;
        }
        if (count > 0) {
            log.info("[TOPUP-JOB] Đã chuyển {} lệnh nạp quá hạn sang trạng thái EXPIRED", count);
        }
        return count;
    }

    // =========================================================================
    // ADMIN: Hang cho khop tay, tien ve sau han & hoan tien
    // =========================================================================

    public List<TopUpOrderResponse> adminListOrders(String statusFilter) {
        SecurityContext.requireAdmin();
        if (statusFilter != null && !statusFilter.isBlank() && !"ALL".equalsIgnoreCase(statusFilter)) {
            TopUpStatus status = TopUpStatus.valueOf(statusFilter.trim().toUpperCase());
            return orderRepository.findByStatusOrderByCreatedAtDesc(status).stream().map(this::toResponse).toList();
        }
        return orderRepository.findAllByOrderByCreatedAtDesc().stream().map(this::toResponse).toList();
    }

    public List<UnmatchedEventResponse> adminListUnmatched() {
        SecurityContext.requireAdmin();
        return unmatchedRepository.findAllByOrderByReceivedAtDesc().stream()
                .map(e -> new UnmatchedEventResponse(
                        e.getId(), e.getWebhookEventId(), e.getPaymentReference(), e.getTransferContent(),
                        e.getAmount(), e.getStatus(), e.getTargetAccountNumber(), e.getTransactionId(),
                        e.getReason(), e.getReviewNote(), e.getReviewedBy(), e.getReviewedAt(), e.getReceivedAt()
                )).toList();
    }

    @Transactional
    public TopUpOrderResponse adminResolveOrder(String orderCode, ResolveTopUpRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        TopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy lệnh nạp " + orderCode));

        if (order.getStatus() != TopUpStatus.MANUAL_REVIEW && order.getStatus() != TopUpStatus.LATE_PAYMENT) {
            throw BusinessException.badRequest("INVALID_STATUS",
                    "Chỉ có thể xử lý thủ công lệnh ở trạng thái MANUAL_REVIEW hoặc LATE_PAYMENT (hiện tại: " + order.getStatus() + ").");
        }

        String action = req.action().trim().toUpperCase();
        BigDecimal creditAmount = order.getReceivedAmount() != null ? order.getReceivedAmount() : order.getAmount();

        if ("CREDIT".equals(action)) {
            Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                    .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));
            String desc = "Admin khớp tay cộng ví lệnh " + order.getOrderCode()
                    + (req.note() != null && !req.note().isBlank() ? " - " + req.note() : "");

            LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                    TransactionType.TOP_UP,
                    cashVault.getId(),
                    order.getDestinationAccountId(),
                    creditAmount,
                    desc,
                    "TOPUP-MANUAL-" + order.getOrderCode(),
                    admin.getUsername(),
                    null,
                    List.of(
                            PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                    .amount(creditAmount).description(desc).build(),
                            PostingLeg.builder().accountId(order.getDestinationAccountId()).entryType(EntryType.CREDIT)
                                    .amount(creditAmount).description(desc).build()
                    )
            );
            order.setStatus(TopUpStatus.SUCCESS);
            order.setTransactionId(posted.transaction().getId());
            order.setReviewedBy(admin.getUsername());
            order.setReviewedAt(Instant.now());
            order.setReviewNote(req.note());
            orderRepository.save(order);

            notificationService.sendTopUpSuccessEmail(order.getCustomerEmail(), order.getOrderCode(),
                    order.getDestinationAccountNumber(), creditAmount, posted.transaction().getReferenceCode());
        } else if ("REFUND".equals(action)) {
            order.setStatus(TopUpStatus.REFUNDED);
            order.setReviewedBy(admin.getUsername());
            order.setReviewedAt(Instant.now());
            order.setReviewNote(req.note());
            orderRepository.save(order);

            notificationService.sendTopUpExceptionEmail(order.getCustomerEmail(), order.getOrderCode(),
                    "REFUNDED", "Đã xác nhận hoàn tiền " + formatVnd(creditAmount) + " VND. Ghi chú: " + (req.note() != null ? req.note() : ""));
        } else {
            throw BusinessException.badRequest("INVALID_ACTION", "Hành động chỉ chấp nhận CREDIT hoặc REFUND.");
        }

        auditClient.logAction("TOPUP_ADMIN_RESOLVED_" + action, "TOPUP_ORDER", order.getOrderCode(),
                null, Map.of("status", order.getStatus(), "note", req.note() != null ? req.note() : ""),
                "Admin " + admin.getUsername() + " xử lý lệnh nạp " + order.getOrderCode() + ": " + action);

        return toResponse(order);
    }

    @Transactional
    public UnmatchedEventResponse adminResolveUnmatched(UUID id, ResolveTopUpRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        TopUpUnmatchedEvent event = unmatchedRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy giao dịch chờ khớp ID=" + id));

        if (!"PENDING_REVIEW".equals(event.getStatus())) {
            throw BusinessException.badRequest("ALREADY_RESOLVED", "Giao dịch này đã được xử lý.");
        }

        String action = req.action().trim().toUpperCase();
        if ("CREDIT".equals(action)) {
            if (req.targetAccountNumber() == null || req.targetAccountNumber().isBlank()) {
                throw BusinessException.badRequest("MISSING_ACCOUNT", "Vui lòng nhập số tài khoản nhận tiền.");
            }
            Account target = accountRepository.findByAccountNumber(req.targetAccountNumber().trim())
                    .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản " + req.targetAccountNumber()));
            Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                    .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));

            String desc = "Admin khớp tay webhook sai nội dung (" + event.getTransferContent() + ")";
            LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                    TransactionType.TOP_UP,
                    cashVault.getId(),
                    target.getId(),
                    event.getAmount(),
                    desc,
                    "TOPUP-UNMATCHED-" + event.getWebhookEventId(),
                    admin.getUsername(),
                    null,
                    List.of(
                            PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                    .amount(event.getAmount()).description(desc).build(),
                            PostingLeg.builder().accountId(target.getId()).entryType(EntryType.CREDIT)
                                    .amount(event.getAmount()).description(desc).build()
                    )
            );
            event.setStatus("CREDITED");
            event.setTargetAccountNumber(target.getAccountNumber());
            event.setTransactionId(posted.transaction().getId());
        } else if ("REFUND".equals(action)) {
            event.setStatus("REFUNDED");
        } else {
            throw BusinessException.badRequest("INVALID_ACTION", "Hành động chỉ chấp nhận CREDIT hoặc REFUND.");
        }

        event.setReviewedBy(admin.getUsername());
        event.setReviewedAt(Instant.now());
        event.setReviewNote(req.note());
        event = unmatchedRepository.save(event);

        return new UnmatchedEventResponse(
                event.getId(), event.getWebhookEventId(), event.getPaymentReference(), event.getTransferContent(),
                event.getAmount(), event.getStatus(), event.getTargetAccountNumber(), event.getTransactionId(),
                event.getReason(), event.getReviewNote(), event.getReviewedBy(), event.getReviewedAt(), event.getReceivedAt()
        );
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private BigDecimal getDailyUsed(UUID userId) {
        Instant startOfDay = LocalDate.now(VN_ZONE).atStartOfDay(VN_ZONE).toInstant();
        BigDecimal sum = orderRepository.sumAmountByUserSinceAndStatuses(
                userId, startOfDay, List.of(TopUpStatus.PENDING_PAYMENT, TopUpStatus.SUCCESS)
        );
        return sum != null ? sum : BigDecimal.ZERO;
    }

    private String generateOrderCode() {
        String datePart = LocalDate.now(VN_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        int rand = ThreadLocalRandom.current().nextInt(100000, 999999);
        return "MBT" + datePart + rand;
    }

    private String buildVietQrUrl(BigDecimal amount, String orderCode) {
        String encodedInfo = URLEncoder.encode(orderCode, StandardCharsets.UTF_8);
        String encodedName = URLEncoder.encode(merchantName, StandardCharsets.UTF_8);
        return String.format(
                "https://img.vietqr.io/image/%s-%s-compact2.png?amount=%s&addInfo=%s&accountName=%s",
                bankBin, merchantAccount, amount.setScale(0, RoundingMode.HALF_UP).toPlainString(), encodedInfo, encodedName
        );
    }

    public String buildCanonicalPayload(String eventId, String orderCode, BigDecimal amount, String paymentRef) {
        return String.join("|",
                eventId != null ? eventId : "",
                orderCode != null ? orderCode : "",
                amount != null ? amount.setScale(4, RoundingMode.HALF_UP).toPlainString() : "0.0000",
                paymentRef != null ? paymentRef : ""
        );
    }

    public String computeHmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot compute HMAC-SHA256 signature", e);
        }
    }

    private boolean verifySignature(String canonicalPayload, String providedSignature) {
        if (providedSignature == null || providedSignature.isBlank()) {
            return false;
        }
        String expected = computeHmacSha256(canonicalPayload);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                providedSignature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
    }

    private String formatVnd(BigDecimal amount) {
        return String.format(Locale.US, "%,.0f", amount != null ? amount : BigDecimal.ZERO);
    }

    private TopUpOrderResponse toResponse(TopUpOrder o) {
        return new TopUpOrderResponse(
                o.getId(), o.getOrderCode(), o.getUserId(), o.getCustomerEmail(),
                o.getDestinationAccountNumber(), o.getAmount(), o.getReceivedAmount(),
                o.getStatus().name(), o.getTransferContent(), o.getQrImageUrl(),
                o.getBankName(), o.getMerchantAccount(), o.getMerchantName(),
                o.getPaymentReference(), o.getTransactionId(), o.getFailureReason(),
                o.getReviewedBy(), o.getReviewedAt(), o.getReviewNote(),
                o.getExpiresAt(), o.getPaidAt(), o.getCreatedAt()
        );
    }
}

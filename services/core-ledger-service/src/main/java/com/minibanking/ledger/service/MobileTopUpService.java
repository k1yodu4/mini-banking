package com.minibanking.ledger.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.ledger.dto.MobileTopUpDtos.*;
import com.minibanking.ledger.entity.*;
import com.minibanking.ledger.repository.AccountRepository;
import com.minibanking.ledger.repository.TransactionRepository;
import com.minibanking.ledger.repository.MobileTopUpOrderRepository;
import com.minibanking.ledger.service.LedgerPostingEngine.PostingLeg;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class MobileTopUpService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<Long> ALLOWED_DENOMINATIONS = List.of(10000L, 20000L, 50000L, 100000L, 200000L, 300000L, 500000L);
    private static final List<String> ALLOWED_CARRIERS = List.of("Viettel", "Vinaphone", "MobiFone", "Vietnamobile");

    private final MobileTopUpOrderRepository orderRepository;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerPostingEngine postingEngine;
    private final MobileTopUpProviderClient providerClient;
    private final NappayTopUpClient nappayClient;
    private final TelegramNotificationService telegramService;
    private final AuditClient auditClient;

    @Value("${app.mobile-topup.discount-rate:0}")
    private BigDecimal discountRate;

    @Value("${app.mobile-topup.provider:mock}")
    private String providerMode;

    public MobileTopUpService(MobileTopUpOrderRepository orderRepository,
                              AccountRepository accountRepository,
                              TransactionRepository transactionRepository,
                              LedgerPostingEngine postingEngine,
                              MobileTopUpProviderClient providerClient,
                              NappayTopUpClient nappayClient,
                              TelegramNotificationService telegramService,
                              AuditClient auditClient) {
        this.orderRepository = orderRepository;
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.postingEngine = postingEngine;
        this.providerClient = providerClient;
        this.nappayClient = nappayClient;
        this.telegramService = telegramService;
        this.auditClient = auditClient;
    }

    public MobileTopUpConfigResponse getConfig() {
        return new MobileTopUpConfigResponse(discountRate, ALLOWED_DENOMINATIONS, ALLOWED_CARRIERS);
    }

    @Transactional
    public MobileTopUpOrderResponse createOrder(String idempotencyKey, CreateMobileTopUpRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu header Idempotency-Key để chống tạo đơn trùng.");
        }
        String cleanKey = idempotencyKey.trim();

        // Chống bấm đúp: trả lại đơn cũ nếu idempotencyKey đã tồn tại
        Optional<MobileTopUpOrder> existing = orderRepository.findByIdempotencyKey(cleanKey);
        if (existing.isPresent()) {
            return toResponse(existing.get());
        }

        if (!req.phoneNumber().trim().equals(req.confirmPhoneNumber().trim())) {
            throw BusinessException.badRequest("PHONE_MISMATCH", "Số điện thoại xác nhận không khớp.");
        }
        String carrier = ALLOWED_CARRIERS.stream()
                .filter(c -> c.equalsIgnoreCase(req.carrier().trim()))
                .findFirst()
                .orElseThrow(() -> BusinessException.badRequest("INVALID_CARRIER", "Nhà mạng không hợp lệ."));

        // Server TU TINH GIA - khong tin gia tu client
        long faceValLong = req.faceValue().setScale(0, RoundingMode.HALF_UP).longValueExact();
        if (!ALLOWED_DENOMINATIONS.contains(faceValLong)) {
            throw BusinessException.badRequest("INVALID_DENOMINATION", "Mệnh giá không hợp lệ. Chỉ hỗ trợ: " + ALLOWED_DENOMINATIONS);
        }
        BigDecimal faceValue = BigDecimal.valueOf(faceValLong).setScale(4, RoundingMode.HALF_UP);
        BigDecimal rate = discountRate.setScale(4, RoundingMode.HALF_UP);
        BigDecimal payableAmount = faceValue.multiply(BigDecimal.ONE.subtract(rate))
                .setScale(0, RoundingMode.HALF_UP)
                .setScale(4, RoundingMode.HALF_UP);

        Account sourceAccount = accountRepository.findByAccountNumber(req.accountNumber().trim())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy tài khoản " + req.accountNumber()));

        if (principal.getRole() != com.minibanking.common.enums.Role.ADMIN
                && !principal.getUserId().equals(sourceAccount.getUserId())) {
            throw BusinessException.forbidden("Bạn không có quyền sử dụng tài khoản này.");
        }
        if (sourceAccount.getAccountType() != AccountType.PAYMENT) {
            throw BusinessException.badRequest("INVALID_ACCOUNT_TYPE", "Chỉ hỗ trợ thanh toán từ tài khoản thanh toán.");
        }

        Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));

        String orderCode = generateOrderCode();
        String desc = "Nạp thẻ " + carrier + " " + req.phoneNumber().trim() + " mệnh giá " + formatVnd(faceValue)
                + "đ (giảm " + rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%) - " + orderCode;

        // Trong CUNG 1 transaction DB: khoa dong vi (SELECT ... FOR UPDATE), tru tien va tao don
        LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                TransactionType.MOBILE_TOPUP,
                sourceAccount.getId(),
                cashVault.getId(),
                payableAmount,
                desc,
                "MOBILE-DEBIT-" + cleanKey,
                principal.getUsername(),
                null,
                List.of(
                        PostingLeg.builder().accountId(sourceAccount.getId()).entryType(EntryType.DEBIT)
                                .amount(payableAmount).description(desc).build(),
                        PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.CREDIT)
                                .amount(payableAmount).description(desc).build()
                )
        );

        MobileTopUpOrder order = MobileTopUpOrder.builder()
                .orderCode(orderCode)
                .idempotencyKey(cleanKey)
                .userId(principal.getUserId())
                .sourceAccountId(sourceAccount.getId())
                .sourceAccountNumber(sourceAccount.getAccountNumber())
                .sourceAccountName(sourceAccount.getAccountName())
                .phoneNumber(req.phoneNumber().trim())
                .carrier(carrier)
                .faceValue(faceValue)
                .discountRate(rate)
                .payableAmount(payableAmount)
                .status(MobileTopUpStatus.PROCESSING)
                .debitTransactionId(posted.transaction().getId())
                .refunded(false)
                .build();
        order = orderRepository.save(order);

        // Goi truc tiep API ben thu 3 (Nappay.vn hoac mock/http)
        if ("nappay".equalsIgnoreCase(providerMode)) {
            NappayTopUpClient.NappayResult npRes = nappayClient.createTopUp(
                    order.getOrderCode(), order.getCarrier(), order.getFaceValue(), order.getPhoneNumber()
            );
            if (!npRes.requestAccepted()) {
                String st = npRes.outerStatus() != null ? npRes.outerStatus() : "";
                // Khong hoan tien khi mat ket noi hoac trung request_id (don co the da duoc tao phia Nappay)
                if ("network_error".equalsIgnoreCase(st) || "requestId_is_existed".equalsIgnoreCase(st)) {
                    order.setFailureReason("Đang chờ xác nhận từ Nappay (" + st + "): " + npRes.message());
                    order = orderRepository.save(order);
                } else {
                    refundOnce(order, "NAPPAY_API", "Nappay từ chối tạo đơn (" + st + "): " + npRes.message());
                    order.setStatus(MobileTopUpStatus.FAILED);
                    order.setCompletedBy("NAPPAY_API");
                    order.setCompletedAt(Instant.now());
                    order.setFailureReason("Nappay lỗi [" + st + "]: " + npRes.message());
                    order = orderRepository.save(order);
                    auditClient.logAction("MOBILE_TOPUP_FAILED_NAPPAY", "MOBILE_TOPUP", orderCode,
                            Map.of("status", "PROCESSING"),
                            Map.of("status", "FAILED", "outerStatus", st, "refunded", order.isRefunded()),
                            "Nappay từ chối đơn " + orderCode + " (" + st + "), đã hoàn tiền");
                }
            } else {
                if (npRes.orderCode() != null && !npRes.orderCode().isBlank()) {
                    order.setCarrierRefCode(npRes.orderCode());
                }
                applyNappayOrderStatus(order, npRes.orderStatus(), npRes.message());
                order = orderRepository.save(order);
            }
            return toResponse(order);
        }

        MobileTopUpProviderClient.ProviderTopUpResult result =
                providerClient.executeTopUp(order.getOrderCode(), order.getPhoneNumber(), order.getCarrier(), order.getFaceValue());

        if (result.success()) {
            order.setStatus(MobileTopUpStatus.SUCCESS);
            order.setCompletedBy("THIRD_PARTY_API");
            order.setCompletedAt(Instant.now());
            order.setCarrierRefCode(result.carrierRefCode());
            order = orderRepository.save(order);

            auditClient.logAction("MOBILE_TOPUP_SUCCESS_AUTO", "MOBILE_TOPUP", orderCode,
                    Map.of("status", "PROCESSING"),
                    Map.of("status", "SUCCESS", "carrierRefCode", result.carrierRefCode(), "phone", order.getPhoneNumber()),
                    "Nạp thẻ tự động thành công qua API bên thứ 3: " + orderCode);
        } else {
            refundOnce(order, "THIRD_PARTY_API", "Hoàn tiền tự động do API bên thứ 3 thất bại: " + result.message());
            order.setStatus(MobileTopUpStatus.FAILED);
            order.setCompletedBy("THIRD_PARTY_API");
            order.setCompletedAt(Instant.now());
            order.setFailureReason(result.message());
            order = orderRepository.save(order);

            auditClient.logAction("MOBILE_TOPUP_FAILED_AUTO_REFUND", "MOBILE_TOPUP", orderCode,
                    Map.of("status", "PROCESSING"),
                    Map.of("status", "FAILED", "reason", result.message(), "refunded", order.isRefunded()),
                    "Nạp thẻ tự động thất bại, đã hoàn tiền: " + orderCode);

            telegramService.notifyNewMobileTopUpOrder(
                    order.getOrderCode(), order.getSourceAccountNumber(), order.getSourceAccountName(),
                    order.getPhoneNumber(), order.getCarrier(), order.getFaceValue(), order.getPayableAmount()
            );
        }

        return toResponse(order);
    }

    /**
     * Nhan callback tu Nappay.vn (POST JSON hoac GET query string).
     * Xac thuc callback_sign = md5(partner_key + order_code), sau do GOI getstatus xac nhan trang thai that.
     */
    @Transactional
    public void handleNappayCallback(String requestId, String nappayOrderCode, String callbackSign) {
        if (!nappayClient.verifyCallbackSign(nappayOrderCode, callbackSign)) {
            throw BusinessException.unauthorized("Chữ ký callback Nappay không hợp lệ.");
        }
        if (requestId == null || requestId.isBlank()) {
            return;
        }
        Optional<MobileTopUpOrder> opt = orderRepository.findByOrderCodeForUpdate(requestId.trim().toUpperCase());
        if (opt.isEmpty()) {
            return;
        }
        MobileTopUpOrder order = opt.get();
        if (order.getStatus() == MobileTopUpStatus.SUCCESS || order.getStatus() == MobileTopUpStatus.FAILED
                || order.getStatus() == MobileTopUpStatus.CANCELLED) {
            return; // Idempotent: chi xu ly 1 lan
        }
        if (nappayOrderCode != null && !nappayOrderCode.isBlank()) {
            order.setCarrierRefCode(nappayOrderCode.trim());
        }
        NappayTopUpClient.NappayResult check = nappayClient.getStatus(order.getOrderCode(), nappayOrderCode);
        if (check.requestAccepted()) {
            applyNappayOrderStatus(order, check.orderStatus(), check.message());
            orderRepository.save(order);
        }
    }

    /**
     * Tra cuu thu cong trang thai don voi Nappay (getstatus).
     */
    @Transactional
    public MobileTopUpOrderResponse syncNappayStatus(String orderCode) {
        SecurityContext.requireAuthenticated();
        MobileTopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn nạp thẻ " + orderCode));
        if (order.getCarrierRefCode() == null || order.getCarrierRefCode().isBlank()) {
            throw BusinessException.badRequest("MISSING_ORDER_CODE", "Đơn này chưa có mã order_code từ Nappay.");
        }
        NappayTopUpClient.NappayResult check = nappayClient.getStatus(order.getOrderCode(), order.getCarrierRefCode());
        if (check.requestAccepted()) {
            applyNappayOrderStatus(order, check.orderStatus(), check.message());
            order = orderRepository.save(order);
        }
        return toResponse(order);
    }

    /**
     * Job dinh ky (30s): Tu dong goi getstatus cho cac don Nappay dang PROCESSING
     * phong truong hop callback bi lỡ (Nappay khong tu retry callback).
     */
    @Scheduled(fixedDelayString = "${app.nappay.poll-interval-ms:30000}")
    @Transactional
    public void pollProcessingNappayOrders() {
        if (!"nappay".equalsIgnoreCase(providerMode) || !nappayClient.isConfigured()) {
            return;
        }
        List<MobileTopUpOrder> pending = orderRepository.findByStatusOrderByCreatedAtDesc(MobileTopUpStatus.PROCESSING);
        for (MobileTopUpOrder item : pending) {
            if (item.getCarrierRefCode() == null || item.getCarrierRefCode().isBlank()) {
                continue;
            }
            orderRepository.findByOrderCodeForUpdate(item.getOrderCode()).ifPresent(locked -> {
                if (locked.getStatus() == MobileTopUpStatus.PROCESSING) {
                    NappayTopUpClient.NappayResult check = nappayClient.getStatus(locked.getOrderCode(), locked.getCarrierRefCode());
                    if (check.requestAccepted()) {
                        applyNappayOrderStatus(locked, check.orderStatus(), check.message());
                        orderRepository.save(locked);
                    }
                }
            });
        }
    }

    public Object getNappayProducts() {
        SecurityContext.requireAdmin();
        return nappayClient.getProductList();
    }

    public Object getNappayBalance() {
        SecurityContext.requireAdmin();
        return nappayClient.getBalance();
    }

    private void applyNappayOrderStatus(MobileTopUpOrder order, String nappayStatus, String message) {
        if (nappayStatus == null) return;
        String st = nappayStatus.trim().toLowerCase();
        switch (st) {
            case "completed" -> {
                order.setStatus(MobileTopUpStatus.SUCCESS);
                order.setCompletedBy("NAPPAY_API");
                order.setCompletedAt(Instant.now());
                order.setFailureReason(null);
                auditClient.logAction("MOBILE_TOPUP_SUCCESS_NAPPAY", "MOBILE_TOPUP", order.getOrderCode(),
                        Map.of("status", "PROCESSING"),
                        Map.of("status", "SUCCESS", "nappayOrderCode", String.valueOf(order.getCarrierRefCode())),
                        "Nappay hoàn thành đơn " + order.getOrderCode());
            }
            case "canceled" -> {
                refundOnce(order, "NAPPAY_API", "Hoàn tiền tự động do Nappay hủy đơn (" + order.getOrderCode() + ")");
                order.setStatus(MobileTopUpStatus.FAILED);
                order.setCompletedBy("NAPPAY_API");
                order.setCompletedAt(Instant.now());
                order.setFailureReason("Đơn đã bị hủy trên Nappay (đã hoàn tiền vào ví).");
                auditClient.logAction("MOBILE_TOPUP_CANCELED_NAPPAY", "MOBILE_TOPUP", order.getOrderCode(),
                        Map.of("status", "PROCESSING"),
                        Map.of("status", "FAILED", "refunded", order.isRefunded()),
                        "Nappay hủy đơn " + order.getOrderCode() + ", đã hoàn tiền tự động");
            }
            case "failed" -> {
                // Theo tai lieu Nappay: failed CHUA hoan tien tu dong -> giu PROCESSING de kiem tra / cho canceled
                order.setFailureReason("Nappay báo nạp lỗi (chưa hoàn tiền tự động, đang chờ trạng thái cuối canceled/completed): "
                        + (message != null ? message : ""));
            }
            default -> {
                // pending, processing, hold, none: giu nguyen PROCESSING
            }
        }
    }

    public List<MobileTopUpOrderResponse> listMyOrders() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        return orderRepository.findByUserIdOrderByCreatedAtDesc(principal.getUserId())
                .stream().map(this::toResponse).toList();
    }

    /**
     * Khach hang tu huy don khi chua co Admin nao nhan (status == PENDING).
     * Tu dong hoan tien DUNG 1 LAN.
     */
    @Transactional
    public MobileTopUpOrderResponse cancelOrder(String orderCode) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        MobileTopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn nạp thẻ " + orderCode));

        if (!principal.getUserId().equals(order.getUserId()) && principal.getRole() != com.minibanking.common.enums.Role.ADMIN) {
            throw BusinessException.forbidden("Bạn không có quyền hủy đơn này.");
        }
        if (order.getStatus() != MobileTopUpStatus.PENDING) {
            throw BusinessException.badRequest("CANNOT_CANCEL",
                    "Chỉ có thể hủy đơn khi chưa có admin nhận xử lý (trạng thái hiện tại: " + order.getStatus() + ").");
        }

        refundOnce(order, principal.getUsername(), "Khách hàng hủy đơn khi chưa ai nhận");
        order.setStatus(MobileTopUpStatus.CANCELLED);
        order.setFailureReason("Khách hàng đã hủy đơn.");
        order = orderRepository.save(order);

        auditClient.logAction("MOBILE_TOPUP_CANCELLED", "MOBILE_TOPUP", order.getOrderCode(),
                Map.of("status", "PENDING"), Map.of("status", "CANCELLED", "refunded", order.isRefunded()),
                "Hủy đơn nạp thẻ " + order.getOrderCode() + " và hoàn tiền tự động");

        return toResponse(order);
    }

    // =========================================================================
    // ADMIN: Nhan don -> Hoan thanh / Tu choi + Hoan tien tu dong
    // =========================================================================

    public List<MobileTopUpOrderResponse> adminListOrders(String statusFilter) {
        SecurityContext.requireAdmin();
        if (statusFilter != null && !statusFilter.isBlank() && !"ALL".equalsIgnoreCase(statusFilter)) {
            MobileTopUpStatus status = MobileTopUpStatus.valueOf(statusFilter.trim().toUpperCase());
            return orderRepository.findByStatusOrderByCreatedAtDesc(status).stream().map(this::toResponse).toList();
        }
        return orderRepository.findAllByOrderByCreatedAtDesc().stream().map(this::toResponse).toList();
    }

    @Transactional
    public MobileTopUpOrderResponse adminClaimOrder(String orderCode) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        MobileTopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn nạp thẻ " + orderCode));

        if (order.getStatus() != MobileTopUpStatus.PENDING) {
            throw BusinessException.conflict("ALREADY_CLAIMED",
                    "Đơn này đã được nhận hoặc đã xử lý (Trạng thái: " + order.getStatus()
                            + (order.getClaimedBy() != null ? ", người nhận: " + order.getClaimedBy() : "") + ").");
        }

        order.setStatus(MobileTopUpStatus.PROCESSING);
        order.setClaimedBy(admin.getUsername());
        order.setClaimedAt(Instant.now());
        order = orderRepository.save(order);

        auditClient.logAction("MOBILE_TOPUP_CLAIMED", "MOBILE_TOPUP", order.getOrderCode(),
                Map.of("status", "PENDING"), Map.of("status", "PROCESSING", "claimedBy", admin.getUsername()),
                "Admin " + admin.getUsername() + " nhận đơn nạp thẻ " + order.getOrderCode());

        return toResponse(order);
    }

    @Transactional
    public MobileTopUpOrderResponse adminCompleteOrder(String orderCode, CompleteMobileTopUpRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        MobileTopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn nạp thẻ " + orderCode));

        if (order.getStatus() != MobileTopUpStatus.PROCESSING) {
            throw BusinessException.badRequest("INVALID_STATUS",
                    "Vui lòng bấm Nhận đơn trước khi Hoàn thành (trạng thái hiện tại: " + order.getStatus() + ").");
        }
        if (order.getClaimedBy() != null && !order.getClaimedBy().equals(admin.getUsername())) {
            throw BusinessException.forbidden("Đơn này đang được xử lý bởi admin khác: " + order.getClaimedBy());
        }

        order.setStatus(MobileTopUpStatus.SUCCESS);
        order.setCompletedBy(admin.getUsername());
        order.setCompletedAt(Instant.now());
        order.setCarrierRefCode(req.carrierRefCode().trim());
        order = orderRepository.save(order);

        auditClient.logAction("MOBILE_TOPUP_COMPLETED", "MOBILE_TOPUP", order.getOrderCode(),
                Map.of("status", "PROCESSING"),
                Map.of("status", "SUCCESS", "completedBy", admin.getUsername(), "carrierRefCode", order.getCarrierRefCode()),
                "Admin " + admin.getUsername() + " hoàn thành đơn " + order.getOrderCode() + " (Mã GD nhà mạng: " + order.getCarrierRefCode() + ")");

        return toResponse(order);
    }

    @Transactional
    public MobileTopUpOrderResponse adminRejectOrder(String orderCode, RejectMobileTopUpRequest req) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        MobileTopUpOrder order = orderRepository.findByOrderCodeForUpdate(orderCode.trim().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy đơn nạp thẻ " + orderCode));

        if (order.getStatus() != MobileTopUpStatus.PENDING && order.getStatus() != MobileTopUpStatus.PROCESSING) {
            throw BusinessException.badRequest("INVALID_STATUS",
                    "Không thể từ chối đơn ở trạng thái " + order.getStatus());
        }
        if (order.getStatus() == MobileTopUpStatus.PROCESSING
                && order.getClaimedBy() != null && !order.getClaimedBy().equals(admin.getUsername())) {
            throw BusinessException.forbidden("Đơn này đang được xử lý bởi admin khác: " + order.getClaimedBy());
        }

        String oldStatus = order.getStatus().name();
        refundOnce(order, admin.getUsername(), "Hoàn tiền do từ chối đơn nạp thẻ: " + req.reason().trim());

        order.setStatus(MobileTopUpStatus.FAILED);
        order.setCompletedBy(admin.getUsername());
        order.setCompletedAt(Instant.now());
        order.setFailureReason(req.reason().trim());
        order = orderRepository.save(order);

        auditClient.logAction("MOBILE_TOPUP_REJECTED", "MOBILE_TOPUP", order.getOrderCode(),
                Map.of("status", oldStatus),
                Map.of("status", "FAILED", "reason", order.getFailureReason(), "refunded", order.isRefunded()),
                "Admin " + admin.getUsername() + " từ chối đơn " + order.getOrderCode() + " và tự động hoàn tiền");

        return toResponse(order);
    }

    private void refundOnce(MobileTopUpOrder order, String actor, String reason) {
        if (order.isRefunded()) {
            return;
        }
        Account cashVault = accountRepository.findByAccountNumber(LedgerPostingEngine.SYSTEM_CASH_VAULT_NUMBER)
                .orElseThrow(() -> BusinessException.notFound("Thiếu tài khoản hệ thống SYSTEM_CASH_VAULT"));
        String desc = reason + " (" + order.getOrderCode() + ")";

        LedgerPostingEngine.PostedResult posted = postingEngine.postDoubleEntry(
                TransactionType.MOBILE_TOPUP_REFUND,
                cashVault.getId(),
                order.getSourceAccountId(),
                order.getPayableAmount(),
                desc,
                "MOBILE-REFUND-" + order.getOrderCode(),
                actor,
                order.getDebitTransactionId(),
                List.of(
                        PostingLeg.builder().accountId(cashVault.getId()).entryType(EntryType.DEBIT)
                                .amount(order.getPayableAmount()).description(desc).build(),
                        PostingLeg.builder().accountId(order.getSourceAccountId()).entryType(EntryType.CREDIT)
                                .amount(order.getPayableAmount()).description(desc).build()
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

    private String generateOrderCode() {
        String datePart = LocalDate.now(VN_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        int rand = ThreadLocalRandom.current().nextInt(100000, 999999);
        return "MCT" + datePart + rand;
    }

    private String formatVnd(BigDecimal amount) {
        return String.format(Locale.US, "%,.0f", amount != null ? amount : BigDecimal.ZERO);
    }

    private MobileTopUpOrderResponse toResponse(MobileTopUpOrder o) {
        return new MobileTopUpOrderResponse(
                o.getId(), o.getOrderCode(), o.getSourceAccountNumber(), o.getSourceAccountName(),
                o.getPhoneNumber(), o.getCarrier(), o.getFaceValue(), o.getDiscountRate(), o.getPayableAmount(),
                o.getStatus().name(), o.isRefunded(), o.getDebitTransactionId(), o.getRefundTransactionId(),
                o.getClaimedBy(), o.getClaimedAt(), o.getCompletedBy(), o.getCompletedAt(),
                o.getCarrierRefCode(), o.getFailureReason(), o.getCreatedAt()
        );
    }
}

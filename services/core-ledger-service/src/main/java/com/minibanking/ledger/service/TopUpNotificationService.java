package com.minibanking.ledger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

@Service
public class TopUpNotificationService {

    private static final Logger log = LoggerFactory.getLogger(TopUpNotificationService.class);

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String mailFrom;

    public void sendTopUpSuccessEmail(String toEmail, String orderCode, String accountNumber, BigDecimal amount, String refCode) {
        String subject = "[Mini-Banking] Nạp tiền thành công - " + orderCode;
        String body = String.format(
                "Xin chào Quý khách,\n\n" +
                "Lệnh nạp tiền %s đã được xác nhận THÀNH CÔNG.\n" +
                "- Số tiền cộng ví: %s VND\n" +
                "- Tài khoản nhận: %s\n" +
                "- Mã giao dịch sổ cái: %s\n\n" +
                "Quý khách có thể kiểm tra biến động số dư trong mục Lịch sử nạp tiền hoặc Lịch sử giao dịch.\n\n" +
                "Trân trọng,\nMini-Banking",
                orderCode, formatVnd(amount), accountNumber, refCode != null ? refCode : "N/A"
        );
        sendEmailSafe(toEmail, subject, body);
    }

    public void sendTopUpExceptionEmail(String toEmail, String orderCode, String status, String reason) {
        String subject = "[Mini-Banking] Cập nhật lệnh nạp tiền " + orderCode + " (" + status + ")";
        String body = String.format(
                "Xin chào Quý khách,\n\n" +
                "Lệnh nạp tiền %s đang ở trạng thái: %s.\n" +
                "Chi tiết: %s\n\n" +
                "Bộ phận vận hành sẽ kiểm tra và xử lý sớm nhất nếu có phát sinh tiền về.\n\n" +
                "Trân trọng,\nMini-Banking",
                orderCode, status, reason != null ? reason : "Vui lòng kiểm tra trên hệ thống."
        );
        sendEmailSafe(toEmail, subject, body);
    }

    private void sendEmailSafe(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) {
            log.info("[TOPUP-MAIL] Bỏ qua gửi mail vì chưa có email khách hàng | subject={}", subject);
            return;
        }
        if (mailSender != null && mailFrom != null && !mailFrom.isBlank()) {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(mailFrom);
                msg.setTo(toEmail.trim());
                msg.setSubject(subject);
                msg.setText(body);
                mailSender.send(msg);
                log.info("[TOPUP-MAIL] Đã gửi Gmail tới {} | {}", toEmail, subject);
            } catch (Exception e) {
                log.warn("[TOPUP-MAIL] Không thể gửi Gmail tới {} ({}): {}", toEmail, subject, e.getMessage());
            }
        } else {
            log.info("[TOPUP-MAIL] (Chưa cấu hình SMTP) To={} | {} | {}", toEmail, subject, body.replace("\n", " "));
        }
    }

    private String formatVnd(BigDecimal amount) {
        if (amount == null) return "0";
        NumberFormat nf = NumberFormat.getNumberInstance(Locale.US);
        nf.setMaximumFractionDigits(0);
        return nf.format(amount);
    }
}

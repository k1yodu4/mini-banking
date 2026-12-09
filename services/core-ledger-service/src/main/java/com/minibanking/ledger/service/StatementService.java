package com.minibanking.ledger.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.minibanking.ledger.entity.Account;
import com.minibanking.ledger.entity.EntryType;
import com.minibanking.ledger.entity.LedgerEntry;
import com.minibanking.ledger.entity.NormalBalance;
import com.minibanking.ledger.repository.LedgerEntryRepository;
import lombok.Builder;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Service
public class StatementService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(VN_ZONE);
    private static final DecimalFormat MONEY_FMT = new DecimalFormat("#,##0.##");

    private final AccountLedgerService accountLedgerService;
    private final LedgerEntryRepository ledgerEntryRepository;

    public StatementService(AccountLedgerService accountLedgerService,
                            LedgerEntryRepository ledgerEntryRepository) {
        this.accountLedgerService = accountLedgerService;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @Data
    @Builder
    public static class StatementData {
        private Account account;
        private LocalDate fromDate;
        private LocalDate toDate;
        private BigDecimal openingBalance;
        private BigDecimal totalDebit;
        private BigDecimal totalCredit;
        private BigDecimal closingBalance;
        private List<LedgerEntry> entries;
    }

    public StatementData buildStatement(Long accountId, LocalDate fromDate, LocalDate toDate) {
        Account account = accountLedgerService.getAccountById(accountId);
        LocalDate effectiveFrom = fromDate != null ? fromDate : LocalDate.now().minusMonths(1);
        LocalDate effectiveTo = toDate != null ? toDate : LocalDate.now();

        Instant startInstant = effectiveFrom.atStartOfDay(VN_ZONE).toInstant();
        Instant endInstant = effectiveTo.plusDays(1).atStartOfDay(VN_ZONE).toInstant();

        List<Object[]> beforeSums = ledgerEntryRepository.sumAccountEntriesBefore(account.getId(), startInstant);
        BigDecimal debitBefore = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal creditBefore = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        for (Object[] row : beforeSums) {
            EntryType et = (EntryType) row[0];
            BigDecimal sum = ((BigDecimal) row[1]).setScale(4, RoundingMode.HALF_UP);
            if (et == EntryType.DEBIT) {
                debitBefore = sum;
            } else {
                creditBefore = sum;
            }
        }

        BigDecimal opening = account.getNormalBalance() == NormalBalance.CREDIT
                ? creditBefore.subtract(debitBefore)
                : debitBefore.subtract(creditBefore);

        List<LedgerEntry> entries = ledgerEntryRepository.findStatementEntries(account.getId(), startInstant, endInstant);
        BigDecimal periodDebit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal periodCredit = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        for (LedgerEntry e : entries) {
            if (e.getEntryType() == EntryType.DEBIT) {
                periodDebit = periodDebit.add(e.getAmount());
            } else {
                periodCredit = periodCredit.add(e.getAmount());
            }
        }

        BigDecimal closing = account.getNormalBalance() == NormalBalance.CREDIT
                ? opening.add(periodCredit).subtract(periodDebit)
                : opening.add(periodDebit).subtract(periodCredit);

        return StatementData.builder()
                .account(account)
                .fromDate(effectiveFrom)
                .toDate(effectiveTo)
                .openingBalance(opening)
                .totalDebit(periodDebit)
                .totalCredit(periodCredit)
                .closingBalance(closing)
                .entries(entries)
                .build();
    }

    public byte[] exportCsv(Long accountId, LocalDate fromDate, LocalDate toDate) {
        StatementData data = buildStatement(accountId, fromDate, toDate);
        StringBuilder sb = new StringBuilder();
        // UTF-8 BOM for Excel compatibility
        sb.append('\uFEFF');
        sb.append("SAO KE TAI KHOAN NGAN HANG MINI-BANKING\n");
        sb.append("So tai khoan,").append(escapeCsv(data.getAccount().getAccountNumber())).append("\n");
        sb.append("Chu tai khoan,").append(escapeCsv(data.getAccount().getAccountName())).append("\n");
        sb.append("Loai tai khoan,").append(data.getAccount().getAccountType()).append("\n");
        sb.append("Ky sao ke,").append(data.getFromDate()).append(" -> ").append(data.getToDate()).append("\n");
        sb.append("So du dau ky,").append(data.getOpeningBalance().toPlainString()).append("\n\n");

        sb.append("Thoi gian,Ma tham chieu,Ghi No (DEBIT -),Ghi Co (CREDIT +),So du sau GD,Dien giai\n");
        for (LedgerEntry e : data.getEntries()) {
            String debitStr = e.getEntryType() == EntryType.DEBIT ? e.getAmount().toPlainString() : "0";
            String creditStr = e.getEntryType() == EntryType.CREDIT ? e.getAmount().toPlainString() : "0";
            sb.append(DT_FMT.format(e.getCreatedAt())).append(",")
                    .append(escapeCsv(e.getReferenceCode())).append(",")
                    .append(debitStr).append(",")
                    .append(creditStr).append(",")
                    .append(e.getBalanceAfter().toPlainString()).append(",")
                    .append(escapeCsv(e.getDescription()))
                    .append("\n");
        }
        sb.append("\nTong phat sinh No,").append(data.getTotalDebit().toPlainString()).append("\n");
        sb.append("Tong phat sinh Co,").append(data.getTotalCredit().toPlainString()).append("\n");
        sb.append("So du cuoi ky,").append(data.getClosingBalance().toPlainString()).append("\n");

        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportPdf(Long accountId, LocalDate fromDate, LocalDate toDate) {
        StatementData data = buildStatement(accountId, fromDate, toDate);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document(PageSize.A4.rotate(), 30, 30, 30, 30);
            PdfWriter.getInstance(doc, out);
            doc.open();

            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, new Color(15, 23, 42));
            Font subFont = FontFactory.getFont(FontFactory.HELVETICA, 10, new Color(71, 85, 105));
            Font boldFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.BLACK);
            Font headerFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, Color.WHITE);
            Font cellFont = FontFactory.getFont(FontFactory.HELVETICA, 9, Color.BLACK);

            Paragraph title = new Paragraph("MINI-BANKING - ACCOUNT STATEMENT (SAO KE TAI KHOAN)", titleFont);
            title.setSpacingAfter(8);
            doc.add(title);

            doc.add(new Paragraph("Account Number: " + data.getAccount().getAccountNumber()
                    + "   |   Holder: " + data.getAccount().getAccountName()
                    + "   |   Type: " + data.getAccount().getAccountType(), boldFont));
            doc.add(new Paragraph("Period: " + data.getFromDate() + " to " + data.getToDate()
                    + "   |   Currency: " + data.getAccount().getCurrency(), subFont));
            Paragraph summary = new Paragraph(
                    "Opening Balance: " + fmt(data.getOpeningBalance())
                            + " VND   |   Total Debit (-): " + fmt(data.getTotalDebit())
                            + " VND   |   Total Credit (+): " + fmt(data.getTotalCredit())
                            + " VND   |   Closing Balance: " + fmt(data.getClosingBalance()) + " VND",
                    boldFont
            );
            summary.setSpacingBefore(6);
            summary.setSpacingAfter(14);
            doc.add(summary);

            PdfPTable table = new PdfPTable(new float[]{18f, 20f, 14f, 14f, 16f, 30f});
            table.setWidthPercentage(100);

            String[] headers = {"Date / Time", "Reference Code", "Debit (-)", "Credit (+)", "Balance After", "Description"};
            for (String h : headers) {
                PdfPCell hc = new PdfPCell(new Phrase(h, headerFont));
                hc.setBackgroundColor(new Color(30, 64, 175));
                hc.setPadding(6);
                table.addCell(hc);
            }

            for (LedgerEntry e : data.getEntries()) {
                addCell(table, DT_FMT.format(e.getCreatedAt()), cellFont, Element.ALIGN_LEFT);
                addCell(table, e.getReferenceCode(), cellFont, Element.ALIGN_LEFT);
                addCell(table, e.getEntryType() == EntryType.DEBIT ? fmt(e.getAmount()) : "-", cellFont, Element.ALIGN_RIGHT);
                addCell(table, e.getEntryType() == EntryType.CREDIT ? fmt(e.getAmount()) : "-", cellFont, Element.ALIGN_RIGHT);
                addCell(table, fmt(e.getBalanceAfter()), cellFont, Element.ALIGN_RIGHT);
                addCell(table, toAsciiSafe(e.getDescription()), cellFont, Element.ALIGN_LEFT);
            }

            doc.add(table);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to export PDF statement", e);
        }
    }

    private void addCell(PdfPTable table, String text, Font font, int align) {
        PdfPCell cell = new PdfPCell(new Phrase(text != null ? text : "", font));
        cell.setPadding(5);
        cell.setHorizontalAlignment(align);
        table.addCell(cell);
    }

    private String fmt(BigDecimal val) {
        return MONEY_FMT.format(val);
    }

    private String escapeCsv(String input) {
        if (input == null) {
            return "";
        }
        if (input.contains(",") || input.contains("\"") || input.contains("\n")) {
            return "\"" + input.replace("\"", "\"\"") + "\"";
        }
        return input;
    }

    private String toAsciiSafe(String input) {
        if (input == null) {
            return "";
        }
        return java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd').replace('Đ', 'D');
    }
}

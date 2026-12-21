package com.minibanking.ledger.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.minibanking.ledger.dto.LedgerDtos.AccountDto;
import com.minibanking.ledger.entity.EntryType;
import com.minibanking.ledger.entity.LedgerEntry;
import com.minibanking.ledger.entity.NormalBalance;
import com.minibanking.ledger.repository.LedgerEntryRepository;
import lombok.Builder;
import lombok.Data;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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
        private AccountDto account;
        private LocalDate fromDate;
        private LocalDate toDate;
        private BigDecimal openingBalance;
        private BigDecimal totalDebit;
        private BigDecimal totalCredit;
        private BigDecimal closingBalance;
        private List<LedgerEntry> entries;
    }

    public StatementData buildStatement(Long accountId, LocalDate fromDate, LocalDate toDate) {
        AccountDto account = accountLedgerService.getAccountDtoById(accountId);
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

    public byte[] exportXlsx(Long accountId, LocalDate fromDate, LocalDate toDate) {
        StatementData data = buildStatement(accountId, fromDate, toDate);
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Sao Ke");

            org.apache.poi.ss.usermodel.Font titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            CellStyle titleStyle = workbook.createCellStyle();
            titleStyle.setFont(titleFont);

            org.apache.poi.ss.usermodel.Font boldFont = workbook.createFont();
            boldFont.setBold(true);
            CellStyle boldStyle = workbook.createCellStyle();
            boldStyle.setFont(boldFont);

            org.apache.poi.ss.usermodel.Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            headerStyle.setBorderBottom(BorderStyle.THIN);
            headerStyle.setBorderTop(BorderStyle.THIN);
            headerStyle.setBorderLeft(BorderStyle.THIN);
            headerStyle.setBorderRight(BorderStyle.THIN);

            DataFormat df = workbook.createDataFormat();
            CellStyle moneyStyle = workbook.createCellStyle();
            moneyStyle.setDataFormat(df.getFormat("#,##0.##"));
            moneyStyle.setAlignment(HorizontalAlignment.RIGHT);
            moneyStyle.setBorderBottom(BorderStyle.THIN);
            moneyStyle.setBorderTop(BorderStyle.THIN);
            moneyStyle.setBorderLeft(BorderStyle.THIN);
            moneyStyle.setBorderRight(BorderStyle.THIN);

            CellStyle boldMoneyStyle = workbook.createCellStyle();
            boldMoneyStyle.cloneStyleFrom(moneyStyle);
            boldMoneyStyle.setFont(boldFont);

            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setBorderBottom(BorderStyle.THIN);
            textStyle.setBorderTop(BorderStyle.THIN);
            textStyle.setBorderLeft(BorderStyle.THIN);
            textStyle.setBorderRight(BorderStyle.THIN);
            textStyle.setWrapText(true);

            int rowIdx = 0;
            Row titleRow = sheet.createRow(rowIdx++);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue("SAO KÊ TÀI KHOẢN NGÂN HÀNG MINI-BANKING");
            titleCell.setCellStyle(titleStyle);

            addMetaRow(sheet, rowIdx++, "Số tài khoản", data.getAccount().getAccountNumber(), boldStyle);
            addMetaRow(sheet, rowIdx++, "Chủ tài khoản", data.getAccount().getAccountName(), boldStyle);
            addMetaRow(sheet, rowIdx++, "Loại tài khoản", String.valueOf(data.getAccount().getAccountType()), boldStyle);
            addMetaRow(sheet, rowIdx++, "Kỳ sao kê", data.getFromDate() + " -> " + data.getToDate(), boldStyle);

            Row openRow = sheet.createRow(rowIdx++);
            Cell openLabel = openRow.createCell(0);
            openLabel.setCellValue("Số dư đầu kỳ");
            openLabel.setCellStyle(boldStyle);
            Cell openVal = openRow.createCell(1);
            openVal.setCellValue(data.getOpeningBalance().doubleValue());
            openVal.setCellStyle(boldMoneyStyle);

            rowIdx++; // blank row

            String[] headers = {"Thời gian", "Mã tham chiếu", "Ghi Nợ (DEBIT -)", "Ghi Có (CREDIT +)", "Số dư sau GD", "Diễn giải"};
            Row headerRow = sheet.createRow(rowIdx++);
            for (int c = 0; c < headers.length; c++) {
                Cell cell = headerRow.createCell(c);
                cell.setCellValue(headers[c]);
                cell.setCellStyle(headerStyle);
            }

            for (LedgerEntry e : data.getEntries()) {
                Row row = sheet.createRow(rowIdx++);
                Cell c0 = row.createCell(0);
                c0.setCellValue(DT_FMT.format(e.getCreatedAt()));
                c0.setCellStyle(textStyle);

                Cell c1 = row.createCell(1);
                c1.setCellValue(e.getReferenceCode() != null ? e.getReferenceCode() : "");
                c1.setCellStyle(textStyle);

                Cell c2 = row.createCell(2);
                c2.setCellValue(e.getEntryType() == EntryType.DEBIT ? e.getAmount().doubleValue() : 0.0);
                c2.setCellStyle(moneyStyle);

                Cell c3 = row.createCell(3);
                c3.setCellValue(e.getEntryType() == EntryType.CREDIT ? e.getAmount().doubleValue() : 0.0);
                c3.setCellStyle(moneyStyle);

                Cell c4 = row.createCell(4);
                c4.setCellValue(e.getBalanceAfter().doubleValue());
                c4.setCellStyle(moneyStyle);

                Cell c5 = row.createCell(5);
                c5.setCellValue(e.getDescription() != null ? e.getDescription() : "");
                c5.setCellStyle(textStyle);
            }

            rowIdx++; // blank row
            addSummaryRow(sheet, rowIdx++, "Tổng phát sinh Nợ", data.getTotalDebit(), boldStyle, boldMoneyStyle);
            addSummaryRow(sheet, rowIdx++, "Tổng phát sinh Có", data.getTotalCredit(), boldStyle, boldMoneyStyle);
            addSummaryRow(sheet, rowIdx++, "Số dư cuối kỳ", data.getClosingBalance(), boldStyle, boldMoneyStyle);

            // Auto-fit column width for every column with generous padding
            int[] minWidths = {22, 26, 20, 20, 22, 42};
            for (int c = 0; c < headers.length; c++) {
                sheet.autoSizeColumn(c);
                int padded = sheet.getColumnWidth(c) + 1024;
                int minWidth = minWidths[c] * 256;
                int maxWidth = 80 * 256;
                sheet.setColumnWidth(c, Math.min(maxWidth, Math.max(minWidth, padded)));
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to export XLSX statement", e);
        }
    }

    private void addMetaRow(Sheet sheet, int rowIdx, String label, String value, CellStyle labelStyle) {
        Row row = sheet.createRow(rowIdx);
        Cell c0 = row.createCell(0);
        c0.setCellValue(label);
        c0.setCellStyle(labelStyle);
        Cell c1 = row.createCell(1);
        c1.setCellValue(value != null ? value : "");
    }

    private void addSummaryRow(Sheet sheet, int rowIdx, String label, BigDecimal value,
                               CellStyle labelStyle, CellStyle moneyStyle) {
        Row row = sheet.createRow(rowIdx);
        Cell c0 = row.createCell(0);
        c0.setCellValue(label);
        c0.setCellStyle(labelStyle);
        Cell c1 = row.createCell(1);
        c1.setCellValue(value != null ? value.doubleValue() : 0.0);
        c1.setCellStyle(moneyStyle);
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
                    + "   |   Holder: " + toAsciiSafe(data.getAccount().getAccountName())
                    + "   |   Type: " + data.getAccount().getAccountType(), boldFont));
            doc.add(new Paragraph("Period: " + data.getFromDate() + " to " + data.getToDate()
                    + "   |   Currency: " + data.getAccount().getCurrency(), subFont));
            Paragraph summary = new Paragraph(
                    "Opening Balance: " + fmt(data.getOpeningBalance())
                            + " VND   |   Total Debit : " + fmt(data.getTotalDebit())
                            + " VND   |   Total Credit : " + fmt(data.getTotalCredit())
                            + " VND   |   Closing Balance: " + fmt(data.getClosingBalance()) + " VND",
                    boldFont
            );
            summary.setSpacingBefore(6);
            summary.setSpacingAfter(14);
            doc.add(summary);

            String[] headers = {"Date / Time", "Reference Code", "Debit (-)", "Credit (+)", "Balance After", "Description"};
            int[] maxLens = new int[headers.length];
            for (int i = 0; i < headers.length; i++) {
                maxLens[i] = headers[i].length();
            }
            for (LedgerEntry e : data.getEntries()) {
                String dt = DT_FMT.format(e.getCreatedAt());
                String ref = e.getReferenceCode() != null ? e.getReferenceCode() : "";
                String deb = e.getEntryType() == EntryType.DEBIT ? fmt(e.getAmount()) : "-";
                String cre = e.getEntryType() == EntryType.CREDIT ? fmt(e.getAmount()) : "-";
                String bal = fmt(e.getBalanceAfter());
                String desc = toAsciiSafe(e.getDescription());
                maxLens[0] = Math.max(maxLens[0], dt.length());
                maxLens[1] = Math.max(maxLens[1], ref.length());
                maxLens[2] = Math.max(maxLens[2], deb.length());
                maxLens[3] = Math.max(maxLens[3], cre.length());
                maxLens[4] = Math.max(maxLens[4], bal.length());
                maxLens[5] = Math.max(maxLens[5], Math.min(desc.length(), 55));
            }
            float[] colWidths = new float[headers.length];
            for (int i = 0; i < headers.length; i++) {
                colWidths[i] = Math.max(10f, maxLens[i] + 4f);
            }

            PdfPTable table = new PdfPTable(colWidths);
            table.setWidthPercentage(100);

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

    private String toAsciiSafe(String input) {
        if (input == null) {
            return "";
        }
        return java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd').replace('Đ', 'D');
    }
}

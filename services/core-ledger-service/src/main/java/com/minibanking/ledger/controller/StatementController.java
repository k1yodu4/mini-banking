package com.minibanking.ledger.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.ledger.service.StatementService;
import com.minibanking.ledger.service.StatementService.StatementData;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/statements")
public class StatementController {

    private final StatementService statementService;

    public StatementController(StatementService statementService) {
        this.statementService = statementService;
    }

    @GetMapping
    public ApiResponse<StatementData> previewStatement(
            @RequestParam(name = "accountId") Long accountId,
            @RequestParam(name = "fromDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(name = "toDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return ApiResponse.ok(statementService.buildStatement(accountId, fromDate, toDate));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportStatement(
            @RequestParam(name = "accountId") Long accountId,
            @RequestParam(name = "fromDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(name = "toDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(name = "format", defaultValue = "PDF") String format) {
        boolean isXlsx = "XLSX".equalsIgnoreCase(format) || "EXCEL".equalsIgnoreCase(format);
        byte[] content;
        String ext;
        MediaType mediaType;
        if (isXlsx) {
            content = statementService.exportXlsx(accountId, fromDate, toDate);
            ext = "xlsx";
            mediaType = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        } else {
            content = statementService.exportPdf(accountId, fromDate, toDate);
            ext = "pdf";
            mediaType = MediaType.APPLICATION_PDF;
        }
        String filename = "statement_acc_" + accountId + "." + ext;

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(mediaType)
                .body(content);
    }
}

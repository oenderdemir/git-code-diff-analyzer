package com.example.diffanalyzer.controller;

import com.example.diffanalyzer.model.request.DiffRequest;
import com.example.diffanalyzer.model.response.DiffReportResponse;
import com.example.diffanalyzer.service.CsvReportService;
import com.example.diffanalyzer.service.DiffOrchestratorService;
import com.example.diffanalyzer.service.ExcelReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * REST controller exposing the diff analysis API.
 */
@RestController
@RequestMapping("/api/diff")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Diff Analysis", description = "Git revision diff analysis operations")
public class DiffAnalysisController {

    private static final MediaType EXCEL_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final MediaType CSV_MEDIA_TYPE = MediaType.parseMediaType("text/csv");

    private final DiffOrchestratorService diffOrchestratorService;
    private final ExcelReportService excelReportService;
    private final CsvReportService csvReportService;

    @PostMapping("/analyze")
    @Operation(
            summary = "Analyze Java code differences between two Git revisions",
            description = "Runs fast AST analysis first and performs selective GumTree analysis for relevant method body changes.",
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Diff analysis completed successfully",
                            content = @Content(schema = @Schema(implementation = DiffReportResponse.class))),
                    @ApiResponse(responseCode = "400", description = "Invalid request"),
                    @ApiResponse(responseCode = "500", description = "Unexpected server error")
            })
    public ResponseEntity<DiffReportResponse> analyze(@Valid @RequestBody DiffRequest request) {
        log.info("Received diff analysis request for repository: {}", request.getRepoPath());
        DiffReportResponse response = diffOrchestratorService.analyze(request);
        log.info("Diff analysis completed for repository: {}, analyzed files: {}",
                request.getRepoPath(),
                response.getSummary().getTotalFiles());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/analyze/excel")
    @Operation(
            summary = "Export Java diff analysis as Excel",
            description = "Generates the same diff analysis output and returns it as an Excel workbook with summary, review, file and change sheets.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Excel report generated successfully"),
                    @ApiResponse(responseCode = "400", description = "Invalid request"),
                    @ApiResponse(responseCode = "500", description = "Unexpected server error")
            })
    public ResponseEntity<byte[]> analyzeExcel(@Valid @RequestBody DiffRequest request) {
        log.info("Received Excel diff analysis request for repository: {}", request.getRepoPath());
        DiffReportResponse response = diffOrchestratorService.analyze(request);
        byte[] excelBytes = excelReportService.generateExcelReport(response);
        String fileName = buildReportFileName(request, "xlsx");

        log.info("Excel diff analysis completed for repository: {}, exported files: {}",
                request.getRepoPath(),
                response.getSummary().getTotalFiles());

        return ResponseEntity.ok()
                .contentType(EXCEL_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(excelBytes);
    }

    @PostMapping("/analyze/csv")
    @Operation(
            summary = "Export Java diff analysis as CSV",
            description = "Generates the same diff analysis output and returns it as a flat CSV file optimized for spreadsheet review.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "CSV report generated successfully"),
                    @ApiResponse(responseCode = "400", description = "Invalid request"),
                    @ApiResponse(responseCode = "500", description = "Unexpected server error")
            })
    public ResponseEntity<byte[]> analyzeCsv(@Valid @RequestBody DiffRequest request) {
        log.info("Received CSV diff analysis request for repository: {}", request.getRepoPath());
        DiffReportResponse response = diffOrchestratorService.analyze(request);
        byte[] csvBytes = csvReportService.generateCsvReport(response);
        String fileName = buildReportFileName(request, "csv");

        log.info("CSV diff analysis completed for repository: {}, exported files: {}",
                request.getRepoPath(),
                response.getSummary().getTotalFiles());

        return ResponseEntity.ok()
                .contentType(CSV_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(csvBytes);
    }

    private String buildReportFileName(DiffRequest request, String extension) {
        String oldRevision = abbreviateRevision(request.getOldRevision());
        String newRevision = abbreviateRevision(request.getNewRevision());
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT));
        return "diff-report-" + oldRevision + "-to-" + newRevision + "-" + timestamp + "." + extension;
    }

    private String abbreviateRevision(String revision) {
        if (revision == null || revision.isBlank()) {
            return "unknown";
        }
        return revision.length() <= 8 ? revision : revision.substring(0, 8);
    }
}

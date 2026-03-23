package com.example.diffanalyzer.service;

import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.DiffReportResponse;
import com.example.diffanalyzer.model.response.FileDiffResult;
import com.example.diffanalyzer.model.response.ReviewAssessment;
import com.example.diffanalyzer.model.response.ReviewFinding;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.ConditionalFormattingRule;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.PatternFormatting;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetConditionalFormatting;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Produces Excel reports from the JSON diff analysis output.
 */
@Service
public class ExcelReportService {

    public byte[] generateExcelReport(DiffReportResponse reportResponse) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            CellStyle headerStyle = createHeaderStyle(workbook);
            CellStyle contentStyle = createContentStyle(workbook);
            Map<ImportanceLevel, CellStyle> importanceStyles = createImportanceStyles(workbook);

            buildExecutiveSummarySheet(workbook, headerStyle, contentStyle, reportResponse);
            buildSummarySheet(workbook, headerStyle, contentStyle, reportResponse);
            buildReviewSheet(workbook, headerStyle, contentStyle, importanceStyles, reportResponse.getReviewAssessment());
            buildManualValidationSheet(workbook, headerStyle, contentStyle, reportResponse.getReviewAssessment());
            buildHighSignalSheet(workbook, headerStyle, contentStyle, importanceStyles, reportResponse.getHighSignalFiles());
            buildFilesSheet(workbook, headerStyle, contentStyle, importanceStyles, reportResponse.getFiles());
            buildChangesSheet(workbook, headerStyle, contentStyle, importanceStyles, reportResponse.getFiles());

            workbook.write(outputStream);
            return outputStream.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to generate Excel report", exception);
        }
    }

    private void buildExecutiveSummarySheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            DiffReportResponse reportResponse) {
        Sheet sheet = workbook.createSheet("Executive Summary");
        createHeaderRow(sheet, headerStyle, "Section", "Details");
        freezeAndFilter(sheet, 2, 0);

        ReviewAssessment reviewAssessment = reportResponse.getReviewAssessment();
        int rowIndex = 1;
        rowIndex = addKeyValueRow(sheet, rowIndex, "General Conclusion", reviewAssessment.getGeneralConclusion(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "Critical Files", reportResponse.getSummary().getCriticalFiles(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "Important Files", reportResponse.getSummary().getImportantFiles(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "High Signal Files", reportResponse.getHighSignalFiles().size(), contentStyle);
        rowIndex++;

        rowIndex = addListSection(sheet, rowIndex, headerStyle, contentStyle, "Definitely Critical",
                reviewAssessment.getDefinitelyCriticalChanges().stream()
                        .map(this::summarizeReviewFinding)
                        .limit(10)
                        .toList());
        rowIndex = addListSection(sheet, rowIndex, headerStyle, contentStyle, "Potentially Critical",
                reviewAssessment.getPotentiallyCriticalChanges().stream()
                        .map(this::summarizeReviewFinding)
                        .limit(10)
                        .toList());
        rowIndex = addListSection(sheet, rowIndex, headerStyle, contentStyle, "Manual Validation Points",
                reviewAssessment.getManualValidationPoints().stream()
                        .limit(10)
                        .toList());

        autoSize(sheet, 2);
    }

    private void buildSummarySheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            DiffReportResponse reportResponse) {
        Sheet sheet = workbook.createSheet("Summary");
        createHeaderRow(sheet, headerStyle, "Metric", "Value");
        freezeAndFilter(sheet, 2, 0);

        int rowIndex = 1;
        rowIndex = addKeyValueRow(sheet, rowIndex, "Total Files", reportResponse.getSummary().getTotalFiles(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "Changed Files", reportResponse.getSummary().getChangedFiles(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "Important Files", reportResponse.getSummary().getImportantFiles(), contentStyle);
        rowIndex = addKeyValueRow(sheet, rowIndex, "Critical Files", reportResponse.getSummary().getCriticalFiles(), contentStyle);
        addKeyValueRow(sheet, rowIndex + 1, "General Conclusion", reportResponse.getReviewAssessment().getGeneralConclusion(), contentStyle);
        autoSize(sheet, 2);
    }

    private void buildReviewSheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            Map<ImportanceLevel, CellStyle> importanceStyles,
            ReviewAssessment reviewAssessment) {
        Sheet sheet = workbook.createSheet("Review");
        createHeaderRow(sheet, headerStyle, "Flag", "Category", "File", "Importance", "Rationale", "Change Types", "Targets");
        int dataRowCount = reviewAssessment.getDefinitelyCriticalChanges().size()
                + reviewAssessment.getPotentiallyCriticalChanges().size()
                + reviewAssessment.getRefactorOrNoiseChanges().size();
        freezeAndFilter(sheet, 7, dataRowCount);

        int rowIndex = 1;
        rowIndex = addReviewFindings(sheet, rowIndex, "Definitely Critical", reviewAssessment.getDefinitelyCriticalChanges(), contentStyle, importanceStyles);
        rowIndex = addReviewFindings(sheet, rowIndex, "Potentially Critical", reviewAssessment.getPotentiallyCriticalChanges(), contentStyle, importanceStyles);
        addReviewFindings(sheet, rowIndex, "Refactor / Noise", reviewAssessment.getRefactorOrNoiseChanges(), contentStyle, importanceStyles);

        applyImportanceConditionalFormatting(sheet, 3, dataRowCount);
        autoSize(sheet, 7);
    }

    private void buildManualValidationSheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            ReviewAssessment reviewAssessment) {
        Sheet sheet = workbook.createSheet("Manual Validation");
        createHeaderRow(sheet, headerStyle, "Order", "Validation Point");
        freezeAndFilter(sheet, 2, reviewAssessment.getManualValidationPoints().size());

        int rowIndex = 1;
        for (String point : reviewAssessment.getManualValidationPoints()) {
            Row row = sheet.createRow(rowIndex);
            createStyledNumberCell(row, 0, rowIndex, contentStyle);
            createStyledCell(row, 1, point, contentStyle);
            rowIndex++;
        }

        autoSize(sheet, 2);
    }

    private void buildHighSignalSheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            Map<ImportanceLevel, CellStyle> importanceStyles,
            List<FileDiffResult> highSignalFiles) {
        Sheet sheet = workbook.createSheet("High Signal");
        createHeaderRow(sheet, headerStyle, "Flag", "File", "Importance", "Summary", "Change Count");
        freezeAndFilter(sheet, 5, highSignalFiles.size());

        int rowIndex = 1;
        for (FileDiffResult file : highSignalFiles) {
            Row row = sheet.createRow(rowIndex++);
            createStyledCell(row, 0, importanceFlag(file.getImportance()), importanceStyles.get(file.getImportance()));
            createStyledCell(row, 1, file.getFilePath(), contentStyle);
            createStyledCell(row, 2, file.getImportance().name(), importanceStyles.get(file.getImportance()));
            createStyledCell(row, 3, file.getSummaryText(), contentStyle);
            createStyledNumberCell(row, 4, file.getChanges().size(), contentStyle);
        }

        applyImportanceConditionalFormatting(sheet, 2, highSignalFiles.size());
        autoSize(sheet, 5);
    }

    private void buildFilesSheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            Map<ImportanceLevel, CellStyle> importanceStyles,
            List<FileDiffResult> files) {
        Sheet sheet = workbook.createSheet("Files");
        createHeaderRow(sheet, headerStyle, "Flag", "File", "Importance", "Summary", "Change Count");
        freezeAndFilter(sheet, 5, files.size());

        int rowIndex = 1;
        for (FileDiffResult file : files) {
            Row row = sheet.createRow(rowIndex++);
            createStyledCell(row, 0, importanceFlag(file.getImportance()), importanceStyles.get(file.getImportance()));
            createStyledCell(row, 1, file.getFilePath(), contentStyle);
            createStyledCell(row, 2, file.getImportance().name(), importanceStyles.get(file.getImportance()));
            createStyledCell(row, 3, file.getSummaryText(), contentStyle);
            createStyledNumberCell(row, 4, file.getChanges().size(), contentStyle);
        }

        applyImportanceConditionalFormatting(sheet, 2, files.size());
        autoSize(sheet, 5);
    }

    private void buildChangesSheet(
            Workbook workbook,
            CellStyle headerStyle,
            CellStyle contentStyle,
            Map<ImportanceLevel, CellStyle> importanceStyles,
            List<FileDiffResult> files) {
        Sheet sheet = workbook.createSheet("Changes");
        createHeaderRow(sheet, headerStyle,
                "Flag",
                "File",
                "Importance",
                "Change Type",
                "Target",
                "Line Range",
                "Old Value",
                "New Value",
                "Old Start Line",
                "Old End Line",
                "New Start Line",
                "New End Line",
                "Score");
        freezeAndFilter(sheet, 13, files.stream().mapToInt(file -> Math.max(file.getChanges().size(), 1)).sum());
        int changeCount = files.stream().mapToInt(file -> file.getChanges().size()).sum();

        int rowIndex = 1;
        for (FileDiffResult file : files) {
            for (CodeChange change : file.getChanges()) {
                Row row = sheet.createRow(rowIndex++);
                createStyledCell(row, 0, importanceFlag(file.getImportance()), importanceStyles.get(file.getImportance()));
                createStyledCell(row, 1, file.getFilePath(), contentStyle);
                createStyledCell(row, 2, file.getImportance().name(), importanceStyles.get(file.getImportance()));
                createStyledCell(row, 3, change.getType().name(), contentStyle);
                createStyledCell(row, 4, nullSafe(change.getTarget()), contentStyle);
                createStyledCell(row, 5, formatLineRange(change), contentStyle);
                createStyledCell(row, 6, nullSafe(change.getOldValue()), contentStyle);
                createStyledCell(row, 7, nullSafe(change.getNewValue()), contentStyle);
                writeNullableNumber(row.createCell(8), change.getOldStartLine(), contentStyle);
                writeNullableNumber(row.createCell(9), change.getOldEndLine(), contentStyle);
                writeNullableNumber(row.createCell(10), change.getNewStartLine(), contentStyle);
                writeNullableNumber(row.createCell(11), change.getNewEndLine(), contentStyle);
                createStyledNumberCell(row, 12, change.getScore(), contentStyle);
            }
        }

        applyImportanceConditionalFormatting(sheet, 2, changeCount);
        autoSize(sheet, 13);
    }

    private int addReviewFindings(
            Sheet sheet,
            int rowIndex,
            String category,
            List<ReviewFinding> findings,
            CellStyle contentStyle,
            Map<ImportanceLevel, CellStyle> importanceStyles) {
        for (ReviewFinding finding : findings) {
            Row row = sheet.createRow(rowIndex++);
            createStyledCell(row, 0, importanceFlag(finding.getImportance()), importanceStyles.get(finding.getImportance()));
            createStyledCell(row, 1, category, contentStyle);
            createStyledCell(row, 2, finding.getFilePath(), contentStyle);
            createStyledCell(row, 3, finding.getImportance().name(), importanceStyles.get(finding.getImportance()));
            createStyledCell(row, 4, finding.getRationale(), contentStyle);
            createStyledCell(row, 5, String.join(", ", finding.getRelatedChangeTypes().stream()
                    .map(Enum::name)
                    .toList()), contentStyle);
            createStyledCell(row, 6, String.join(", ", finding.getTargets()), contentStyle);
        }
        return rowIndex;
    }

    private void createHeaderRow(Sheet sheet, CellStyle headerStyle, String... headers) {
        Row headerRow = sheet.createRow(0);
        for (int index = 0; index < headers.length; index++) {
            Cell cell = headerRow.createCell(index);
            cell.setCellValue(headers[index]);
            cell.setCellStyle(headerStyle);
        }
    }

    private int addKeyValueRow(Sheet sheet, int rowIndex, String key, Object value, CellStyle contentStyle) {
        Row row = sheet.createRow(rowIndex);
        createStyledCell(row, 0, key, contentStyle);
        createStyledCell(row, 1, value == null ? "" : String.valueOf(value), contentStyle);
        return rowIndex + 1;
    }

    private int addListSection(
            Sheet sheet,
            int rowIndex,
            CellStyle headerStyle,
            CellStyle contentStyle,
            String sectionTitle,
            List<String> items) {
        Row sectionHeader = sheet.createRow(rowIndex++);
        Cell headerCell = sectionHeader.createCell(0);
        headerCell.setCellValue(sectionTitle);
        headerCell.setCellStyle(headerStyle);

        if (items.isEmpty()) {
            Row row = sheet.createRow(rowIndex++);
            createStyledCell(row, 0, "No items", contentStyle);
            return rowIndex;
        }

        for (String item : items) {
            Row row = sheet.createRow(rowIndex++);
            createStyledCell(row, 0, item, contentStyle);
        }
        return rowIndex + 1;
    }

    private String importanceFlag(ImportanceLevel importanceLevel) {
        return switch (importanceLevel) {
            case CRITICAL -> "!!";
            case HIGH -> "!";
            case MEDIUM -> "~";
            case LOW -> "-";
            case IGNORE -> ".";
        };
    }

    private void writeNullableNumber(Cell cell, Integer value, CellStyle cellStyle) {
        cell.setCellStyle(cellStyle);
        if (value == null) {
            cell.setCellValue("");
            return;
        }
        cell.setCellValue(value);
    }

    private CellStyle createHeaderStyle(Workbook workbook) {
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());

        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private CellStyle createContentStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setVerticalAlignment(VerticalAlignment.TOP);
        style.setWrapText(true);
        return style;
    }

    private Map<ImportanceLevel, CellStyle> createImportanceStyles(Workbook workbook) {
        Map<ImportanceLevel, CellStyle> styles = new EnumMap<>(ImportanceLevel.class);
        styles.put(ImportanceLevel.CRITICAL, createImportanceStyle(workbook, IndexedColors.RED));
        styles.put(ImportanceLevel.HIGH, createImportanceStyle(workbook, IndexedColors.ORANGE));
        styles.put(ImportanceLevel.MEDIUM, createImportanceStyle(workbook, IndexedColors.YELLOW));
        styles.put(ImportanceLevel.LOW, createImportanceStyle(workbook, IndexedColors.GREY_25_PERCENT));
        styles.put(ImportanceLevel.IGNORE, createImportanceStyle(workbook, IndexedColors.LIGHT_CORNFLOWER_BLUE));
        return styles;
    }

    private CellStyle createImportanceStyle(Workbook workbook, IndexedColors color) {
        Font font = workbook.createFont();
        font.setBold(true);
        if (color == IndexedColors.RED || color == IndexedColors.ORANGE) {
            font.setColor(IndexedColors.WHITE.getIndex());
        }

        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setFillForegroundColor(color.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private void createStyledCell(Row row, int columnIndex, String value, CellStyle cellStyle) {
        Cell cell = row.createCell(columnIndex);
        cell.setCellValue(value);
        cell.setCellStyle(cellStyle);
    }

    private void createStyledNumberCell(Row row, int columnIndex, Number value, CellStyle cellStyle) {
        Cell cell = row.createCell(columnIndex);
        cell.setCellValue(value.doubleValue());
        cell.setCellStyle(cellStyle);
    }

    private void freezeAndFilter(Sheet sheet, int columnCount, int dataRowCount) {
        sheet.createFreezePane(0, 1);
        int lastRow = Math.max(1, dataRowCount + 1);
        sheet.setAutoFilter(new CellRangeAddress(0, lastRow - 1, 0, columnCount - 1));
    }

    private void applyImportanceConditionalFormatting(Sheet sheet, int importanceColumnIndex, int dataRowCount) {
        if (dataRowCount <= 0) {
            return;
        }

        String columnName = columnName(importanceColumnIndex);
        String range = columnName + "2:" + columnName + (dataRowCount + 1);
        SheetConditionalFormatting formatting = sheet.getSheetConditionalFormatting();
        CellRangeAddress[] regions = {CellRangeAddress.valueOf(range)};

        addImportanceRule(formatting, regions, columnName, "CRITICAL", IndexedColors.RED);
        addImportanceRule(formatting, regions, columnName, "HIGH", IndexedColors.ORANGE);
        addImportanceRule(formatting, regions, columnName, "MEDIUM", IndexedColors.YELLOW);
        addImportanceRule(formatting, regions, columnName, "LOW", IndexedColors.GREY_25_PERCENT);
        addImportanceRule(formatting, regions, columnName, "IGNORE", IndexedColors.LIGHT_CORNFLOWER_BLUE);
    }

    private void addImportanceRule(
            SheetConditionalFormatting formatting,
            CellRangeAddress[] regions,
            String columnName,
            String importanceValue,
            IndexedColors color) {
        ConditionalFormattingRule rule = formatting.createConditionalFormattingRule(columnName + "2=\"" + importanceValue + "\"");
        PatternFormatting patternFormatting = rule.createPatternFormatting();
        patternFormatting.setFillPattern(PatternFormatting.SOLID_FOREGROUND);
        patternFormatting.setFillBackgroundColor(color.getIndex());
        patternFormatting.setFillForegroundColor(color.getIndex());
        formatting.addConditionalFormatting(regions, rule);
    }

    private String summarizeReviewFinding(ReviewFinding finding) {
        return finding.getFilePath()
                + " | "
                + finding.getImportance().name()
                + " | "
                + finding.getRationale();
    }

    private String formatLineRange(CodeChange change) {
        if (change.getOldStartLine() == null && change.getNewStartLine() == null) {
            return "";
        }
        return "old: " + range(change.getOldStartLine(), change.getOldEndLine())
                + " | new: " + range(change.getNewStartLine(), change.getNewEndLine());
    }

    private String range(Integer start, Integer end) {
        if (start == null && end == null) {
            return "?";
        }
        if (start != null && end != null) {
            return start.equals(end) ? String.valueOf(start) : start + "-" + end;
        }
        return String.valueOf(start != null ? start : end);
    }

    private String columnName(int zeroBasedIndex) {
        StringBuilder builder = new StringBuilder();
        int index = zeroBasedIndex;
        while (index >= 0) {
            builder.insert(0, (char) ('A' + (index % 26)));
            index = (index / 26) - 1;
        }
        return builder.toString();
    }

    private void autoSize(Sheet sheet, int columnCount) {
        IntStream.range(0, columnCount).forEach(sheet::autoSizeColumn);
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }
}

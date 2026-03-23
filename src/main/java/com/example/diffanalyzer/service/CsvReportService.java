package com.example.diffanalyzer.service;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.DiffReportResponse;
import com.example.diffanalyzer.model.response.FileDiffResult;
import com.example.diffanalyzer.model.response.ReviewAssessment;
import com.example.diffanalyzer.model.response.ReviewFinding;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Produces a flat CSV report from the JSON diff analysis output.
 */
@Service
public class CsvReportService {

    public byte[] generateCsvReport(DiffReportResponse reportResponse) {
        StringBuilder builder = new StringBuilder();
        writeHeader(builder);

        Map<String, String> reviewCategories = buildReviewCategoryIndex(reportResponse.getReviewAssessment());
        for (FileDiffResult file : reportResponse.getFiles()) {
            if (file.getChanges().isEmpty()) {
                writeRow(builder, file, null, reviewCategories.getOrDefault(file.getFilePath(), ""));
                continue;
            }

            for (CodeChange change : file.getChanges()) {
                writeRow(builder, file, change, reviewCategories.getOrDefault(file.getFilePath(), ""));
            }
        }

        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void writeHeader(StringBuilder builder) {
        appendCsvLine(builder, List.of(
                "Flag",
                "Review Category",
                "File",
                "Importance",
                "Summary",
                "High Signal",
                "Change Count",
                "Change Type",
                "Target",
                "Line Range",
                "Old Value",
                "New Value",
                "Old Start Line",
                "Old End Line",
                "New Start Line",
                "New End Line",
                "Score"));
    }

    private void writeRow(StringBuilder builder, FileDiffResult file, CodeChange change, String reviewCategory) {
        appendCsvLine(builder, List.of(
                flag(file.getImportance()),
                reviewCategory,
                nullSafe(file.getFilePath()),
                file.getImportance().name(),
                nullSafe(file.getSummaryText()),
                isHighSignal(file) ? "YES" : "NO",
                String.valueOf(file.getChanges().size()),
                change == null ? "" : change.getType().name(),
                change == null ? "" : nullSafe(change.getTarget()),
                change == null ? "" : formatLineRange(change),
                change == null ? "" : nullSafe(change.getOldValue()),
                change == null ? "" : nullSafe(change.getNewValue()),
                number(change == null ? null : change.getOldStartLine()),
                number(change == null ? null : change.getOldEndLine()),
                number(change == null ? null : change.getNewStartLine()),
                number(change == null ? null : change.getNewEndLine()),
                change == null ? "" : String.valueOf(change.getScore())));
    }

    private Map<String, String> buildReviewCategoryIndex(ReviewAssessment reviewAssessment) {
        Map<String, String> categories = new LinkedHashMap<>();
        addCategory(categories, reviewAssessment.getDefinitelyCriticalChanges(), "Definitely Critical");
        addCategory(categories, reviewAssessment.getPotentiallyCriticalChanges(), "Potentially Critical");
        addCategory(categories, reviewAssessment.getRefactorOrNoiseChanges(), "Refactor / Noise");
        return categories;
    }

    private void addCategory(Map<String, String> categories, List<ReviewFinding> findings, String category) {
        for (ReviewFinding finding : findings) {
            categories.putIfAbsent(finding.getFilePath(), category);
        }
    }

    private boolean isHighSignal(FileDiffResult file) {
        return file.getImportance() == ImportanceLevel.CRITICAL || file.getImportance() == ImportanceLevel.HIGH;
    }

    private String flag(ImportanceLevel importanceLevel) {
        return switch (importanceLevel) {
            case CRITICAL -> "!!";
            case HIGH -> "!";
            case MEDIUM -> "~";
            case LOW -> "-";
            case IGNORE -> ".";
        };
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

    private String number(Integer value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private void appendCsvLine(StringBuilder builder, List<String> values) {
        builder.append(values.stream()
                        .map(this::escapeCsv)
                        .collect(Collectors.joining(",")))
                .append(System.lineSeparator());
    }

    private String escapeCsv(String value) {
        String safeValue = value == null ? "" : value;
        boolean mustQuote = safeValue.contains(",")
                || safeValue.contains("\"")
                || safeValue.contains("\n")
                || safeValue.contains("\r");
        String escaped = safeValue.replace("\"", "\"\"");
        return mustQuote ? "\"" + escaped + "\"" : escaped;
    }
}

package com.example.diffanalyzer.service;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.DiffReportResponse;
import com.example.diffanalyzer.model.response.FileDiffResult;
import com.example.diffanalyzer.model.response.ReviewAssessment;
import com.example.diffanalyzer.model.response.ReviewFinding;
import com.example.diffanalyzer.model.response.SummaryDto;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Builds summary metadata and human-readable file summaries.
 */
@Service
public class ReportBuilderService {

    public DiffReportResponse buildReport(List<FileDiffResult> fileDiffResults) {
        List<FileDiffResult> enrichedResults = new ArrayList<>(fileDiffResults);
        enrichedResults.forEach(result -> result.setSummaryText(buildSummaryText(result)));
        List<FileDiffResult> highSignalFiles = enrichedResults.stream()
                .filter(this::isHighSignal)
                .toList();
        ReviewAssessment reviewAssessment = buildReviewAssessment(enrichedResults);

        SummaryDto summary = SummaryDto.builder()
                .totalFiles(enrichedResults.size())
                .changedFiles((int) enrichedResults.stream().filter(result -> !result.getChanges().isEmpty()).count())
                .importantFiles((int) enrichedResults.stream()
                        .filter(result -> result.getImportance().getSeverity() >= ImportanceLevel.HIGH.getSeverity())
                        .count())
                .criticalFiles((int) enrichedResults.stream()
                        .filter(result -> result.getImportance() == ImportanceLevel.CRITICAL)
                        .count())
                .build();

        return DiffReportResponse.builder()
                .summary(summary)
                .reviewAssessment(reviewAssessment)
                .files(enrichedResults)
                .highSignalFiles(highSignalFiles)
                .build();
    }

    public ReviewAssessment buildReviewAssessment(List<FileDiffResult> fileDiffResults) {
        List<ReviewFinding> definitelyCriticalChanges = fileDiffResults.stream()
                .filter(this::isDefinitelyCritical)
                .sorted(reviewFindingOrder())
                .map(this::toReviewFinding)
                .toList();

        List<ReviewFinding> potentiallyCriticalChanges = fileDiffResults.stream()
                .filter(result -> !isDefinitelyCritical(result))
                .filter(this::isPotentiallyCritical)
                .sorted(reviewFindingOrder())
                .map(this::toReviewFinding)
                .toList();

        List<ReviewFinding> refactorOrNoiseChanges = fileDiffResults.stream()
                .filter(result -> !isDefinitelyCritical(result))
                .filter(result -> !isPotentiallyCritical(result))
                .filter(this::isRefactorOrNoise)
                .sorted(reviewFindingOrder())
                .map(this::toReviewFinding)
                .toList();

        return ReviewAssessment.builder()
                .generalConclusion(buildGeneralConclusion(definitelyCriticalChanges, potentiallyCriticalChanges))
                .definitelyCriticalChanges(definitelyCriticalChanges)
                .potentiallyCriticalChanges(potentiallyCriticalChanges)
                .refactorOrNoiseChanges(refactorOrNoiseChanges)
                .manualValidationPoints(buildManualValidationPoints(fileDiffResults))
                .build();
    }

    private String buildSummaryText(FileDiffResult result) {
        String fileName = Path.of(result.getFilePath()).getFileName().toString();
        if (result.getImportance() == ImportanceLevel.IGNORE || result.getChanges().isEmpty()) {
            return fileName + " dosyasında sadece önemsiz değişiklikler bulundu.";
        }

        long publicApiChanges = result.getChanges().stream()
                .filter(change -> change.getType() == ChangeType.METHOD_SIGNATURE_CHANGED
                        || change.getType() == ChangeType.METHOD_RENAMED
                        || change.getType() == ChangeType.INHERITANCE_CHANGED
                        || change.getType() == ChangeType.CLASS_ADDED
                        || change.getType() == ChangeType.CLASS_REMOVED
                        || change.getType() == ChangeType.CLASS_RENAMED)
                .count();
        long methodBodyChanges = countByType(result.getChanges(), ChangeType.METHOD_BODY_CHANGED);
        long fieldChanges = result.getChanges().stream()
                .filter(change -> change.getType() == ChangeType.FIELD_ADDED
                        || change.getType() == ChangeType.FIELD_REMOVED
                        || change.getType() == ChangeType.FIELD_CHANGED)
                .count();

        List<String> parts = new ArrayList<>();
        if (publicApiChanges > 0) {
            parts.add(publicApiChanges + " public API değişikliği");
        }
        if (methodBodyChanges > 0) {
            parts.add(methodBodyChanges + " method body değişikliği");
        }
        if (fieldChanges > 0) {
            parts.add(fieldChanges + " field değişikliği");
        }
        if (parts.isEmpty()) {
            parts.add(result.getChanges().size() + " yapısal değişiklik");
        }

        return fileName + " dosyasında " + String.join(" ve ", parts) + " bulundu.";
    }

    private long countByType(List<CodeChange> changes, ChangeType type) {
        return changes.stream().filter(change -> change.getType() == type).count();
    }

    private boolean isHighSignal(FileDiffResult result) {
        return result.getImportance().getSeverity() >= ImportanceLevel.HIGH.getSeverity()
                || result.getChanges().stream().anyMatch(change ->
                change.getType() == ChangeType.METHOD_BODY_CHANGED
                        || change.getType() == ChangeType.METHOD_SIGNATURE_CHANGED
                        || change.getType() == ChangeType.METHOD_RENAMED
                        || change.getType() == ChangeType.MOVE_AND_REFACTORED
                        || change.getType() == ChangeType.INHERITANCE_CHANGED
                        || change.getType() == ChangeType.CLASS_RENAMED
                        || change.getType() == ChangeType.COPY_ADDED
                        || change.getType() == ChangeType.MODULE_CHANGED
                        || change.getType() == ChangeType.CLASS_MOVED
                        || change.getType() == ChangeType.PACKAGE_CHANGED);
    }

    private boolean isDefinitelyCritical(FileDiffResult result) {
        return result.getImportance() == ImportanceLevel.CRITICAL
                || result.getChanges().stream().anyMatch(change -> change.getType() == ChangeType.METHOD_SIGNATURE_CHANGED
                || change.getType() == ChangeType.METHOD_RENAMED
                || change.getType() == ChangeType.INHERITANCE_CHANGED
                || change.getType() == ChangeType.EXCEPTION_ADDED
                || change.getType() == ChangeType.EXCEPTION_REMOVED
                || change.getType() == ChangeType.NULL_CHECK_ADDED
                || change.getType() == ChangeType.NULL_CHECK_REMOVED
                || change.getType() == ChangeType.RETURN_STATEMENT_CHANGED
                || change.getType() == ChangeType.MOVE_AND_REFACTORED
                || change.getType() == ChangeType.TRY_CATCH_ADDED
                || change.getType() == ChangeType.TRY_CATCH_REMOVED);
    }

    private boolean isPotentiallyCritical(FileDiffResult result) {
        if (result.getChanges().stream().allMatch(change ->
                change.getType() == ChangeType.PACKAGE_CHANGED
                        || change.getType() == ChangeType.MODULE_CHANGED
                        || change.getType() == ChangeType.CLASS_MOVED
                        || change.getType() == ChangeType.CLASS_RENAMED
                        || change.getType() == ChangeType.METHOD_RENAMED
                        || change.getType() == ChangeType.COPY_ADDED)) {
            return false;
        }
        return result.getImportance().getSeverity() >= ImportanceLevel.HIGH.getSeverity()
                || result.getChanges().stream().anyMatch(change -> change.getType() == ChangeType.METHOD_BODY_CHANGED
                || change.getType() == ChangeType.MOVE_AND_REFACTORED
                || change.getType() == ChangeType.ANNOTATION_CHANGED
                || change.getType() == ChangeType.MODIFIER_CHANGED
                || change.getType() == ChangeType.FIELD_CHANGED
                || change.getType() == ChangeType.FIELD_ADDED
                || change.getType() == ChangeType.FIELD_REMOVED
                || change.getType() == ChangeType.METHOD_RENAMED
                || change.getType() == ChangeType.METHOD_ADDED
                || change.getType() == ChangeType.METHOD_REMOVED)
                || isSensitiveFile(result.getFilePath());
    }

    private boolean isRefactorOrNoise(FileDiffResult result) {
        return result.getImportance().getSeverity() <= ImportanceLevel.LOW.getSeverity()
                || result.getChanges().isEmpty()
                || result.getChanges().stream().allMatch(change ->
                change.getType() == ChangeType.PACKAGE_CHANGED
                        || change.getType() == ChangeType.MODULE_CHANGED
                        || change.getType() == ChangeType.CLASS_MOVED
                        || change.getType() == ChangeType.CLASS_RENAMED
                        || change.getType() == ChangeType.METHOD_RENAMED
                        || change.getType() == ChangeType.COPY_ADDED);
    }

    private ReviewFinding toReviewFinding(FileDiffResult result) {
        Set<ChangeType> changeTypes = result.getChanges().stream()
                .map(CodeChange::getType)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> targets = result.getChanges().stream()
                .map(CodeChange::getTarget)
                .filter(target -> target != null && !target.isBlank())
                .distinct()
                .limit(5)
                .toList();

        return ReviewFinding.builder()
                .filePath(result.getFilePath())
                .importance(result.getImportance())
                .rationale(buildRationale(result, changeTypes))
                .relatedChangeTypes(new ArrayList<>(changeTypes))
                .targets(targets)
                .build();
    }

    private String buildGeneralConclusion(
            List<ReviewFinding> definitelyCriticalChanges,
            List<ReviewFinding> potentiallyCriticalChanges) {
        if (!definitelyCriticalChanges.isEmpty()) {
            return "Karşılaştırılan revizyonlar arasında kritik seviyede değişiklikler var. "
                    + definitelyCriticalChanges.size()
                    + " dosya doğrudan kritik, "
                    + potentiallyCriticalChanges.size()
                    + " dosya ise ek manuel doğrulama gerektiriyor.";
        }
        if (!potentiallyCriticalChanges.isEmpty()) {
            return "Doğrudan kritik olarak sınıflanan değişiklik yok, ancak davranışsal etkisi olabilecek dosyalar bulundu. "
                    + potentiallyCriticalChanges.size()
                    + " dosya manuel doğrulama gerektiriyor.";
        }
        return "Belirgin kritik davranış değişikliği sinyali bulunmadı. Çıktının büyük bölümü refactor veya düşük riskli değişikliklerden oluşuyor.";
    }

    private List<String> buildManualValidationPoints(List<FileDiffResult> fileDiffResults) {
        List<String> points = new ArrayList<>();

        fileDiffResults.stream()
                .filter(this::isDefinitelyCritical)
                .limit(5)
                .forEach(result -> points.add(buildCriticalValidationPoint(result)));

        fileDiffResults.stream()
                .filter(result -> result.getChanges().stream().anyMatch(change -> change.getType() == ChangeType.METHOD_BODY_CHANGED))
                .flatMap(result -> result.getChanges().stream()
                        .filter(change -> change.getType() == ChangeType.METHOD_BODY_CHANGED)
                        .map(change -> buildMethodBodyValidationPoint(result, change)))
                .limit(5)
                .forEach(points::add);

        return points.stream().distinct().toList();
    }

    private String buildCriticalValidationPoint(FileDiffResult result) {
        return result.getFilePath()
                + " dosyasında "
                + summarizeChangeTypes(result)
                + " bulundu. Eski ve yeni davranışın iş kuralı, güvenlik ve hata yönetimi etkisi manuel doğrulanmalı.";
    }

    private String buildMethodBodyValidationPoint(FileDiffResult result, CodeChange change) {
        String lineInfo = formatLineInfo(change);
        return result.getFilePath()
                + " içindeki "
                + change.getTarget()
                + " methodunda method body değişikliği var"
                + (lineInfo.isBlank() ? "." : " " + lineInfo + ".")
                + " Bu methodun eski ve yeni davranışı doğrudan karşılaştırılmalı.";
    }

    private String buildRationale(FileDiffResult result, Set<ChangeType> changeTypes) {
        if (changeTypes.contains(ChangeType.MOVE_AND_REFACTORED)) {
            return "Kod taşınmış veya kopyalanmış görünüyor, ancak aynı anda davranışsal değişiklikler de içeriyor. Refactor olarak görülmemeli; eski ve yeni davranış birlikte incelenmeli.";
        }
        if (changeTypes.contains(ChangeType.METHOD_SIGNATURE_CHANGED)) {
            return "Public veya externally consumed API sözleşmesini etkileyebilecek method signature değişikliği içeriyor.";
        }
        if (changeTypes.contains(ChangeType.METHOD_RENAMED)) {
            return "Method rename tespit edildi. Davranış aynı olabilir, ancak çağrım noktaları ve dış API kullanımları kontrol edilmeli.";
        }
        if (changeTypes.contains(ChangeType.INHERITANCE_CHANGED)) {
            return "Inheritance veya base type değişimi uygulamanın davranışını ve veri erişimini etkileyebilir.";
        }
        if (changeTypes.contains(ChangeType.METHOD_BODY_CHANGED)) {
            return "Method body değişikliği içeriyor. Business logic, null-check, exception veya return davranışı etkilenmiş olabilir.";
        }
        if (changeTypes.contains(ChangeType.ANNOTATION_CHANGED) || changeTypes.contains(ChangeType.MODIFIER_CHANGED)) {
            return "Annotation veya modifier değişikliği wiring, validation, transaction veya erişim davranışını etkileyebilir.";
        }
        if (changeTypes.contains(ChangeType.CLASS_RENAMED)) {
            return "Class rename tespit edildi. Bu genelde refactor niteliğindedir, ancak bean adı, serialization ve reflection kullanımları kontrol edilmelidir.";
        }
        if (changeTypes.contains(ChangeType.MODULE_CHANGED)) {
            return "Kod başka bir module taşınmış görünüyor. Bu genelde mimari refactor niteliğindedir, ancak build bağımlılıkları ve component scanning kontrol edilmelidir.";
        }
        if (changeTypes.contains(ChangeType.COPY_ADDED)) {
            return "Benzer kod eski konumunu korurken yeni bir konuma da eklenmiş görünüyor. Bu bir kopyalama/refactor olabilir; duplicate davranış ve yeni wiring etkisi kontrol edilmelidir.";
        }
        if (changeTypes.contains(ChangeType.PACKAGE_CHANGED) || changeTypes.contains(ChangeType.CLASS_MOVED)) {
            return "Çıktı büyük ölçüde refactor veya taşıma niteliği taşıyor. Wiring ve package scanning etkisi kontrol edilmeli.";
        }
        return result.getSummaryText();
    }

    private String summarizeChangeTypes(FileDiffResult result) {
        return result.getChanges().stream()
                .map(CodeChange::getType)
                .distinct()
                .limit(3)
                .map(type -> type.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(", "));
    }

    private String formatLineInfo(CodeChange change) {
        if (change.getOldStartLine() == null && change.getNewStartLine() == null) {
            return "";
        }
        return "(eski satırlar: "
                + lineRange(change.getOldStartLine(), change.getOldEndLine())
                + ", yeni satırlar: "
                + lineRange(change.getNewStartLine(), change.getNewEndLine())
                + ")";
    }

    private String lineRange(Integer start, Integer end) {
        if (start == null && end == null) {
            return "?";
        }
        if (start != null && end != null) {
            return start + "-" + end;
        }
        return String.valueOf(start != null ? start : end);
    }

    private boolean isSensitiveFile(String filePath) {
        String normalized = filePath == null ? "" : filePath.toLowerCase(Locale.ROOT);
        return normalized.contains("security")
                || normalized.contains("auth")
                || normalized.contains("config")
                || normalized.contains("filter")
                || normalized.contains("interceptor")
                || normalized.contains("aspect")
                || normalized.contains("repository")
                || normalized.contains("service");
    }

    private Comparator<FileDiffResult> reviewFindingOrder() {
        return Comparator.comparing((FileDiffResult result) -> result.getImportance().getSeverity()).reversed()
                .thenComparing(FileDiffResult::getFilePath);
    }
}

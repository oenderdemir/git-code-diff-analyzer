package com.example.diffanalyzer.service;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.internal.ParsedClass;
import com.example.diffanalyzer.model.internal.ParsedMethod;
import com.example.diffanalyzer.model.request.DiffRequest;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.FileDiffResult;
import com.example.diffanalyzer.parser.JavaStructureExtractor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Enriches basic analysis results with deeper GumTree-based method diff details.
 */
@Service
@RequiredArgsConstructor
public class AdvancedGumTreeAnalysisService {

    private final BasicJavaAstAnalysisService basicJavaAstAnalysisService;
    private final GumTreeAnalysisService gumTreeAnalysisService;
    private final JavaStructureExtractor javaStructureExtractor;

    public FileDiffResult analyze(String filePath, String oldContent, String newContent, DiffRequest request) {
        FileDiffResult basicResult = basicJavaAstAnalysisService.analyze(filePath, oldContent, newContent, request);
        if (basicResult.getImportance().getSeverity() < ImportanceLevel.MEDIUM.getSeverity()) {
            return basicResult;
        }

        Map<String, ParsedMethod> oldMethods = extractMethodsBySignature(oldContent, request.getJavaVersion());
        Map<String, ParsedMethod> newMethods = extractMethodsBySignature(newContent, request.getJavaVersion());
        List<CodeChange> enrichedChanges = new ArrayList<>(basicResult.getChanges());

        for (CodeChange change : basicResult.getChanges()) {
            if (change.getType() != ChangeType.METHOD_BODY_CHANGED || change.getScore() < 4) {
                continue;
            }

            ParsedMethod oldMethod = oldMethods.get(change.getTarget());
            ParsedMethod newMethod = newMethods.get(change.getTarget());
            if (oldMethod == null || newMethod == null) {
                continue;
            }

            mergeDistinctChanges(enrichedChanges, gumTreeAnalysisService.analyzeMethodDiff(
                    oldMethod.getBody(),
                    newMethod.getBody(),
                    change.getTarget(),
                    request.getJavaVersion()));
        }

        basicResult.setChanges(enrichedChanges);
        basicResult.setImportance(basicJavaAstAnalysisService.calculateImportance(enrichedChanges, oldContent, newContent, request));
        return basicResult;
    }

    private Map<String, ParsedMethod> extractMethodsBySignature(String sourceCode, Integer javaVersion) {
        return javaStructureExtractor.extractClasses(sourceCode, javaVersion).stream()
                .map(ParsedClass::getMethods)
                .flatMap(List::stream)
                .collect(Collectors.toMap(ParsedMethod::getSignature, method -> method, (first, second) -> first, LinkedHashMap::new));
    }

    private void mergeDistinctChanges(List<CodeChange> target, List<CodeChange> candidateChanges) {
        for (CodeChange candidate : candidateChanges) {
            boolean exists = target.stream().anyMatch(existing ->
                    existing.getType() == candidate.getType()
                            && Objects.equals(existing.getTarget(), candidate.getTarget())
                            && Objects.equals(existing.getOldValue(), candidate.getOldValue())
                            && Objects.equals(existing.getNewValue(), candidate.getNewValue()));
            if (!exists) {
                target.add(candidate);
            }
        }
    }
}

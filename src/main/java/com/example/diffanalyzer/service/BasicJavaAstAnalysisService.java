package com.example.diffanalyzer.service;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.internal.ParsedClass;
import com.example.diffanalyzer.model.internal.ParsedField;
import com.example.diffanalyzer.model.internal.ParsedMethod;
import com.example.diffanalyzer.model.request.DiffRequest;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.FileDiffResult;
import com.example.diffanalyzer.parser.JavaStructureExtractor;
import com.example.diffanalyzer.parser.MethodNormalizer;
import com.example.diffanalyzer.util.HashUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Performs the fast AST-based structural comparison for Java files.
 */
@Service
@RequiredArgsConstructor
public class BasicJavaAstAnalysisService {

    private static final Pattern IMPORT_LINES = Pattern.compile("(?m)^\\s*import\\s+.*?;\\s*$");
    private static final Map<String, Integer> ANNOTATION_IMPACT_SCORES = createAnnotationImpactScores();

    private final JavaStructureExtractor javaStructureExtractor;
    private final MethodNormalizer methodNormalizer;
    private final HashUtils hashUtils;

    public FileDiffResult analyze(String filePath, String oldContent, String newContent, DiffRequest request) {
        List<ParsedClass> oldClasses = javaStructureExtractor.extractClasses(oldContent, request.getJavaVersion());
        List<ParsedClass> newClasses = javaStructureExtractor.extractClasses(newContent, request.getJavaVersion());

        List<CodeChange> changes = new ArrayList<>();
        compareClasses(oldClasses, newClasses, request, changes);

        return FileDiffResult.builder()
                .filePath(filePath)
                .importance(determineImportance(changes, oldContent, newContent, request))
                .summaryText("")
                .changes(changes)
                .build();
    }

    public ImportanceLevel calculateImportance(List<CodeChange> changes, String oldContent, String newContent, DiffRequest request) {
        return determineImportance(changes, oldContent, newContent, request);
    }

    private void compareClasses(
            List<ParsedClass> oldClasses,
            List<ParsedClass> newClasses,
            DiffRequest request,
            List<CodeChange> changes) {
        Map<String, ParsedClass> oldClassMap = mapClassesByName(oldClasses);
        Map<String, ParsedClass> newClassMap = mapClassesByName(newClasses);
        Set<String> exactMatches = intersection(oldClassMap.keySet(), newClassMap.keySet());

        List<ParsedClass> unmatchedOldClasses = oldClassMap.values().stream()
                .filter(parsedClass -> !exactMatches.contains(parsedClass.getName()))
                .sorted(Comparator.comparing(ParsedClass::getName))
                .collect(Collectors.toCollection(ArrayList::new));
        List<ParsedClass> unmatchedNewClasses = newClassMap.values().stream()
                .filter(parsedClass -> !exactMatches.contains(parsedClass.getName()))
                .sorted(Comparator.comparing(ParsedClass::getName))
                .collect(Collectors.toCollection(ArrayList::new));

        matchRenamedClasses(unmatchedOldClasses, unmatchedNewClasses, request, changes);

        unmatchedNewClasses.stream()
                .forEach(parsedClass -> changes.add(CodeChange.builder()
                        .type(ChangeType.CLASS_ADDED)
                        .target(parsedClass.getName())
                        .oldValue(null)
                        .newValue(parsedClass.getName())
                        .score(classChangeScore(parsedClass))
                        .build()));

        unmatchedOldClasses.stream()
                .forEach(parsedClass -> changes.add(CodeChange.builder()
                        .type(ChangeType.CLASS_REMOVED)
                        .target(parsedClass.getName())
                        .oldValue(parsedClass.getName())
                        .newValue(null)
                        .score(classChangeScore(parsedClass))
                        .build()));

        for (String className : exactMatches) {
            ParsedClass oldClass = oldClassMap.get(className);
            ParsedClass newClass = newClassMap.get(className);
            compareClassMetadata(oldClass, newClass, changes);
            compareFields(oldClass, newClass, changes);
            compareMethods(oldClass, newClass, request, changes);
        }
    }

    private void compareClassMetadata(ParsedClass oldClass, ParsedClass newClass, List<CodeChange> changes) {
        if (!Objects.equals(oldClass.getModifiers(), newClass.getModifiers())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.MODIFIER_CHANGED)
                    .target(oldClass.getName())
                    .oldValue(joinValues(oldClass.getModifiers()))
                    .newValue(joinValues(newClass.getModifiers()))
                    .score(oldClass.getModifiers().contains("public") || newClass.getModifiers().contains("public") ? 7 : 5)
                    .build());
        }

        if (!Objects.equals(oldClass.getAnnotations(), newClass.getAnnotations())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.ANNOTATION_CHANGED)
                    .target(oldClass.getName())
                    .oldValue(joinValues(oldClass.getAnnotations()))
                    .newValue(joinValues(newClass.getAnnotations()))
                    .score(classAnnotationScore(oldClass, newClass))
                    .build());
        }

        if (!Objects.equals(oldClass.getExtendsTypes(), newClass.getExtendsTypes())
                || !Objects.equals(oldClass.getImplementsTypes(), newClass.getImplementsTypes())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.INHERITANCE_CHANGED)
                    .target(oldClass.getName())
                    .oldValue(describeInheritance(oldClass))
                    .newValue(describeInheritance(newClass))
                    .score(9)
                    .build());
        }
    }

    private void compareFields(ParsedClass oldClass, ParsedClass newClass, List<CodeChange> changes) {
        Map<String, ParsedField> oldFields = oldClass.getFields().stream()
                .collect(Collectors.toMap(ParsedField::getName, field -> field, (first, second) -> first, LinkedHashMap::new));
        Map<String, ParsedField> newFields = newClass.getFields().stream()
                .collect(Collectors.toMap(ParsedField::getName, field -> field, (first, second) -> first, LinkedHashMap::new));

        for (String fieldName : difference(newFields.keySet(), oldFields.keySet())) {
            ParsedField field = newFields.get(fieldName);
            changes.add(CodeChange.builder()
                    .type(ChangeType.FIELD_ADDED)
                    .target(field.qualifiedName())
                    .oldValue(null)
                    .newValue(field.getType())
                    .score(7)
                    .build());
        }

        for (String fieldName : difference(oldFields.keySet(), newFields.keySet())) {
            ParsedField field = oldFields.get(fieldName);
            changes.add(CodeChange.builder()
                    .type(ChangeType.FIELD_REMOVED)
                    .target(field.qualifiedName())
                    .oldValue(field.getType())
                    .newValue(null)
                    .score(7)
                    .build());
        }

        for (String fieldName : intersection(oldFields.keySet(), newFields.keySet())) {
            ParsedField oldField = oldFields.get(fieldName);
            ParsedField newField = newFields.get(fieldName);

            if (!Objects.equals(oldField.getType(), newField.getType())
                    || !Objects.equals(oldField.getModifiers(), newField.getModifiers())) {
                changes.add(CodeChange.builder()
                        .type(ChangeType.FIELD_CHANGED)
                        .target(oldField.qualifiedName())
                        .oldValue(describeField(oldField))
                        .newValue(describeField(newField))
                        .score(7)
                        .build());
            }

            if (!Objects.equals(oldField.getModifiers(), newField.getModifiers())) {
                changes.add(CodeChange.builder()
                        .type(ChangeType.MODIFIER_CHANGED)
                        .target(oldField.qualifiedName())
                        .oldValue(joinValues(oldField.getModifiers()))
                        .newValue(joinValues(newField.getModifiers()))
                        .score(6)
                        .build());
            }

            if (!Objects.equals(oldField.getAnnotations(), newField.getAnnotations())) {
                changes.add(CodeChange.builder()
                        .type(ChangeType.ANNOTATION_CHANGED)
                        .target(oldField.qualifiedName())
                        .oldValue(joinValues(oldField.getAnnotations()))
                        .newValue(joinValues(newField.getAnnotations()))
                        .score(fieldAnnotationScore(oldField, newField))
                        .build());
            }
        }
    }

    private void compareMethods(ParsedClass oldClass, ParsedClass newClass, DiffRequest request, List<CodeChange> changes) {
        Map<String, ParsedMethod> oldMethods = oldClass.getMethods().stream()
                .collect(Collectors.toMap(ParsedMethod::getSignature, method -> method, (first, second) -> first, LinkedHashMap::new));
        Map<String, ParsedMethod> newMethods = newClass.getMethods().stream()
                .collect(Collectors.toMap(ParsedMethod::getSignature, method -> method, (first, second) -> first, LinkedHashMap::new));

        for (String signature : intersection(oldMethods.keySet(), newMethods.keySet())) {
            ParsedMethod oldMethod = oldMethods.get(signature);
            ParsedMethod newMethod = newMethods.get(signature);
            compareSharedMethod(oldMethod, newMethod, request, changes);
        }

        List<ParsedMethod> unmatchedOldMethods = oldMethods.values().stream()
                .filter(method -> !newMethods.containsKey(method.getSignature()))
                .sorted(Comparator.comparing(ParsedMethod::getSignature))
                .collect(Collectors.toCollection(ArrayList::new));
        List<ParsedMethod> unmatchedNewMethods = newMethods.values().stream()
                .filter(method -> !oldMethods.containsKey(method.getSignature()))
                .sorted(Comparator.comparing(ParsedMethod::getSignature))
                .collect(Collectors.toCollection(ArrayList::new));

        matchRenamedMethods(unmatchedOldMethods, unmatchedNewMethods, request, changes);

        Map<String, List<ParsedMethod>> unmatchedOldByName = unmatchedOldMethods.stream()
                .filter(method -> !newMethods.containsKey(method.getSignature()))
                .collect(Collectors.groupingBy(ParsedMethod::getName, LinkedHashMap::new, Collectors.toList()));
        Map<String, List<ParsedMethod>> unmatchedNewByName = unmatchedNewMethods.stream()
                .filter(method -> !oldMethods.containsKey(method.getSignature()))
                .collect(Collectors.groupingBy(ParsedMethod::getName, LinkedHashMap::new, Collectors.toList()));

        for (String methodName : intersection(unmatchedOldByName.keySet(), unmatchedNewByName.keySet())) {
            List<ParsedMethod> oldCandidates = unmatchedOldByName.get(methodName);
            List<ParsedMethod> newCandidates = unmatchedNewByName.get(methodName);

            while (!oldCandidates.isEmpty() && !newCandidates.isEmpty()) {
                ParsedMethod oldMethod = oldCandidates.remove(0);
                ParsedMethod newMethod = pickBestSignatureMatch(oldMethod, newCandidates);
                newCandidates.remove(newMethod);

                changes.add(CodeChange.builder()
                        .type(ChangeType.METHOD_SIGNATURE_CHANGED)
                        .target(newMethod.getSignature())
                        .oldValue(oldMethod.getSignature())
                        .newValue(newMethod.getSignature())
                        .oldStartLine(oldMethod.getStartLine())
                        .oldEndLine(oldMethod.getEndLine())
                        .newStartLine(newMethod.getStartLine())
                        .newEndLine(newMethod.getEndLine())
                        .score(signatureChangeScore(oldMethod, newMethod))
                        .build());

                addModifierAndAnnotationChanges(oldMethod, newMethod, changes);
                addMethodBodyChangeIfNeeded(oldMethod, newMethod, request, changes);
            }
        }

        unmatchedOldByName.values().stream()
                .flatMap(List::stream)
                .sorted(Comparator.comparing(ParsedMethod::getSignature))
                .forEach(method -> changes.add(CodeChange.builder()
                        .type(ChangeType.METHOD_REMOVED)
                        .target(method.getSignature())
                        .oldValue(method.getSignature())
                        .newValue(null)
                        .oldStartLine(method.getStartLine())
                        .oldEndLine(method.getEndLine())
                        .score(methodAddRemoveScore(method))
                        .build()));

        unmatchedNewByName.values().stream()
                .flatMap(List::stream)
                .sorted(Comparator.comparing(ParsedMethod::getSignature))
                .forEach(method -> changes.add(CodeChange.builder()
                        .type(ChangeType.METHOD_ADDED)
                        .target(method.getSignature())
                        .oldValue(null)
                        .newValue(method.getSignature())
                        .newStartLine(method.getStartLine())
                        .newEndLine(method.getEndLine())
                        .score(methodAddRemoveScore(method))
                        .build()));
    }

    private void compareSharedMethod(ParsedMethod oldMethod, ParsedMethod newMethod, DiffRequest request, List<CodeChange> changes) {
        addModifierAndAnnotationChanges(oldMethod, newMethod, changes);
        addMethodBodyChangeIfNeeded(oldMethod, newMethod, request, changes);
    }

    private void addModifierAndAnnotationChanges(ParsedMethod oldMethod, ParsedMethod newMethod, List<CodeChange> changes) {
        if (!Objects.equals(oldMethod.getModifiers(), newMethod.getModifiers())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.MODIFIER_CHANGED)
                    .target(newMethod.getSignature())
                    .oldValue(joinValues(oldMethod.getModifiers()))
                    .newValue(joinValues(newMethod.getModifiers()))
                    .oldStartLine(oldMethod.getStartLine())
                    .oldEndLine(oldMethod.getEndLine())
                    .newStartLine(newMethod.getStartLine())
                    .newEndLine(newMethod.getEndLine())
                    .score(modifierScore(oldMethod, newMethod))
                    .build());
        }

        if (!Objects.equals(oldMethod.getAnnotations(), newMethod.getAnnotations())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.ANNOTATION_CHANGED)
                    .target(newMethod.getSignature())
                    .oldValue(joinValues(oldMethod.getAnnotations()))
                    .newValue(joinValues(newMethod.getAnnotations()))
                    .oldStartLine(oldMethod.getStartLine())
                    .oldEndLine(oldMethod.getEndLine())
                    .newStartLine(newMethod.getStartLine())
                    .newEndLine(newMethod.getEndLine())
                    .score(annotationScore(oldMethod, newMethod))
                    .build());
        }
    }

    private void addMethodBodyChangeIfNeeded(ParsedMethod oldMethod, ParsedMethod newMethod, DiffRequest request, List<CodeChange> changes) {
        String oldNormalized = methodNormalizer.normalize(oldMethod.getBody(), request.isIgnoreWhitespace(), request.isIgnoreComments());
        String newNormalized = methodNormalizer.normalize(newMethod.getBody(), request.isIgnoreWhitespace(), request.isIgnoreComments());

        if (!hashUtils.sha256(oldNormalized).equals(hashUtils.sha256(newNormalized))) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.METHOD_BODY_CHANGED)
                    .target(newMethod.getSignature())
                    .oldValue(null)
                    .newValue(null)
                    .oldStartLine(oldMethod.getStartLine())
                    .oldEndLine(oldMethod.getEndLine())
                    .newStartLine(newMethod.getStartLine())
                    .newEndLine(newMethod.getEndLine())
                    .score(methodBodyScore(oldMethod, newMethod))
                    .build());
        }
    }

    private ImportanceLevel determineImportance(List<CodeChange> changes, String oldContent, String newContent, DiffRequest request) {
        if (!changes.isEmpty()) {
            int maxScore = changes.stream().map(CodeChange::getScore).max(Integer::compareTo).orElse(0);
            return ImportanceLevel.fromScore(maxScore);
        }

        if (Objects.equals(nullSafe(oldContent), nullSafe(newContent))) {
            return ImportanceLevel.IGNORE;
        }

        if (isImportOnlyChange(oldContent, newContent, request)) {
            return ImportanceLevel.IGNORE;
        }

        if (isCommentOrWhitespaceOnlyChange(oldContent, newContent)) {
            return (request.isIgnoreComments() || request.isIgnoreWhitespace()) ? ImportanceLevel.IGNORE : ImportanceLevel.LOW;
        }

        return ImportanceLevel.LOW;
    }

    private boolean isImportOnlyChange(String oldContent, String newContent, DiffRequest request) {
        if (Objects.equals(
                javaStructureExtractor.extractImports(oldContent, request.getJavaVersion()),
                javaStructureExtractor.extractImports(newContent, request.getJavaVersion()))) {
            return false;
        }
        return Objects.equals(normalizeWithoutImports(oldContent, request), normalizeWithoutImports(newContent, request));
    }

    private boolean isCommentOrWhitespaceOnlyChange(String oldContent, String newContent) {
        return Objects.equals(
                methodNormalizer.normalize(oldContent, true, true),
                methodNormalizer.normalize(newContent, true, true));
    }

    private String normalizeWithoutImports(String source, DiffRequest request) {
        String withoutImports = IMPORT_LINES.matcher(nullSafe(source)).replaceAll("");
        return methodNormalizer.normalize(withoutImports, request.isIgnoreWhitespace(), request.isIgnoreComments());
    }

    private Map<String, ParsedClass> mapClassesByName(List<ParsedClass> classes) {
        return classes.stream()
                .collect(Collectors.toMap(ParsedClass::getName, parsedClass -> parsedClass, (first, second) -> first, LinkedHashMap::new));
    }

    private void matchRenamedClasses(
            List<ParsedClass> unmatchedOldClasses,
            List<ParsedClass> unmatchedNewClasses,
            DiffRequest request,
            List<CodeChange> changes) {
        Set<ParsedClass> consumedNewClasses = new HashSet<>();
        List<ParsedClass> matchedOldClasses = new ArrayList<>();

        for (ParsedClass oldClass : unmatchedOldClasses) {
            ParsedClass renamedClass = unmatchedNewClasses.stream()
                    .filter(candidate -> !consumedNewClasses.contains(candidate))
                    .max(Comparator.comparingInt(candidate -> classRenameSimilarity(oldClass, candidate, request)))
                    .filter(candidate -> classRenameSimilarity(oldClass, candidate, request) >= 5)
                    .orElse(null);

            if (renamedClass == null) {
                continue;
            }

            consumedNewClasses.add(renamedClass);
            matchedOldClasses.add(oldClass);
            changes.add(CodeChange.builder()
                    .type(ChangeType.CLASS_RENAMED)
                    .target(renamedClass.getName())
                    .oldValue(oldClass.getName())
                    .newValue(renamedClass.getName())
                    .score(classRenameScore(oldClass, renamedClass))
                    .build());
            compareClassMetadata(oldClass, renamedClass, changes);
            compareFields(oldClass, renamedClass, changes);
            compareMethods(oldClass, renamedClass, request, changes);
        }

        unmatchedOldClasses.removeAll(matchedOldClasses);
        unmatchedNewClasses.removeAll(consumedNewClasses);
    }

    private void matchRenamedMethods(
            List<ParsedMethod> unmatchedOldMethods,
            List<ParsedMethod> unmatchedNewMethods,
            DiffRequest request,
            List<CodeChange> changes) {
        Set<ParsedMethod> consumedNewMethods = new HashSet<>();
        List<ParsedMethod> matchedOldMethods = new ArrayList<>();

        for (ParsedMethod oldMethod : unmatchedOldMethods) {
            ParsedMethod renamedMethod = unmatchedNewMethods.stream()
                    .filter(candidate -> !consumedNewMethods.contains(candidate))
                    .max(Comparator.comparingInt(candidate -> methodRenameSimilarity(oldMethod, candidate, request)))
                    .filter(candidate -> methodRenameSimilarity(oldMethod, candidate, request) >= 8)
                    .orElse(null);

            if (renamedMethod == null) {
                continue;
            }

            consumedNewMethods.add(renamedMethod);
            matchedOldMethods.add(oldMethod);
            changes.add(CodeChange.builder()
                    .type(ChangeType.METHOD_RENAMED)
                    .target(renamedMethod.getSignature())
                    .oldValue(oldMethod.getSignature())
                    .newValue(renamedMethod.getSignature())
                    .oldStartLine(oldMethod.getStartLine())
                    .oldEndLine(oldMethod.getEndLine())
                    .newStartLine(renamedMethod.getStartLine())
                    .newEndLine(renamedMethod.getEndLine())
                    .score(methodRenameScore(oldMethod, renamedMethod))
                    .build());
            addModifierAndAnnotationChanges(oldMethod, renamedMethod, changes);
            addMethodBodyChangeIfNeeded(oldMethod, renamedMethod, request, changes);
        }

        unmatchedOldMethods.removeAll(matchedOldMethods);
        unmatchedNewMethods.removeAll(consumedNewMethods);
    }

    private ParsedMethod pickBestSignatureMatch(ParsedMethod oldMethod, List<ParsedMethod> candidates) {
        return candidates.stream()
                .min(Comparator.comparingInt(candidate -> signatureDistance(oldMethod, candidate)))
                .orElseThrow();
    }

    private int signatureDistance(ParsedMethod oldMethod, ParsedMethod candidate) {
        int distance = Math.abs(oldMethod.getParameterTypes().size() - candidate.getParameterTypes().size()) * 3;
        distance += Objects.equals(oldMethod.getReturnType(), candidate.getReturnType()) ? 0 : 2;
        distance += Objects.equals(oldMethod.getModifiers(), candidate.getModifiers()) ? 0 : 1;
        return distance;
    }

    private int classRenameSimilarity(ParsedClass oldClass, ParsedClass newClass, DiffRequest request) {
        int score = 0;
        score += intersection(fieldShapes(oldClass), fieldShapes(newClass)).size() * 2;
        score += intersection(methodShapes(oldClass, request), methodShapes(newClass, request)).size() * 3;
        score += intersection(methodBodyHashes(oldClass, request), methodBodyHashes(newClass, request)).size() * 2;
        score += oldClass.getFields().size() == newClass.getFields().size() ? 1 : 0;
        score += oldClass.getMethods().size() == newClass.getMethods().size() ? 1 : 0;
        score += Objects.equals(oldClass.getExtendsTypes(), newClass.getExtendsTypes()) ? 1 : 0;
        score += Objects.equals(oldClass.getImplementsTypes(), newClass.getImplementsTypes()) ? 1 : 0;
        score += Objects.equals(oldClass.getModifiers(), newClass.getModifiers()) ? 1 : 0;
        return score;
    }

    private int methodRenameSimilarity(ParsedMethod oldMethod, ParsedMethod newMethod, DiffRequest request) {
        if (Objects.equals(oldMethod.getName(), newMethod.getName())) {
            return 0;
        }

        int score = 0;
        score += Objects.equals(oldMethod.getReturnType(), newMethod.getReturnType()) ? 2 : 0;
        score += Objects.equals(oldMethod.getParameterTypes(), newMethod.getParameterTypes()) ? 3 : 0;
        score += Objects.equals(oldMethod.getModifiers(), newMethod.getModifiers()) ? 1 : 0;
        score += Objects.equals(oldMethod.getAnnotations(), newMethod.getAnnotations()) ? 1 : 0;
        score += sameNormalizedBody(oldMethod, newMethod, request) ? 4 : 0;
        if (!sameNormalizedBody(oldMethod, newMethod, request)
                && Objects.equals(oldMethod.getReturnType(), newMethod.getReturnType())
                && Objects.equals(oldMethod.getParameterTypes(), newMethod.getParameterTypes())) {
            score += 1;
        }
        return score;
    }

    private boolean sameNormalizedBody(ParsedMethod oldMethod, ParsedMethod newMethod, DiffRequest request) {
        return normalizedMethodHash(oldMethod, request).equals(normalizedMethodHash(newMethod, request));
    }

    private String normalizedMethodHash(ParsedMethod method, DiffRequest request) {
        String normalized = methodNormalizer.normalize(method.getBody(), request.isIgnoreWhitespace(), request.isIgnoreComments());
        return hashUtils.sha256(normalized);
    }

    private Set<String> fieldShapes(ParsedClass parsedClass) {
        return parsedClass.getFields().stream()
                .map(field -> field.getName() + ":" + field.getType())
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private Set<String> methodShapes(ParsedClass parsedClass, DiffRequest request) {
        return parsedClass.getMethods().stream()
                .map(method -> method.getName()
                        + "|"
                        + joinValues(method.getParameterTypes())
                        + ":"
                        + method.getReturnType()
                        + "|"
                        + normalizedMethodHash(method, request))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private Set<String> methodBodyHashes(ParsedClass parsedClass, DiffRequest request) {
        return parsedClass.getMethods().stream()
                .map(method -> normalizedMethodHash(method, request))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private Set<String> intersection(Set<String> first, Set<String> second) {
        return first.stream().filter(second::contains).collect(Collectors.toCollection(TreeSet::new));
    }

    private Set<String> difference(Set<String> first, Set<String> second) {
        return first.stream().filter(item -> !second.contains(item)).collect(Collectors.toCollection(TreeSet::new));
    }

    private String describeInheritance(ParsedClass parsedClass) {
        return "extends=" + joinValues(parsedClass.getExtendsTypes()) + ", implements=" + joinValues(parsedClass.getImplementsTypes());
    }

    private String describeField(ParsedField field) {
        return "type=" + field.getType() + ", modifiers=" + joinValues(field.getModifiers());
    }

    private String joinValues(Collection<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return values.stream().sorted().collect(Collectors.joining(","));
    }

    private int classChangeScore(ParsedClass parsedClass) {
        return parsedClass.getModifiers().contains("public") ? 9 : 8;
    }

    private int classRenameScore(ParsedClass oldClass, ParsedClass newClass) {
        return (oldClass.getModifiers().contains("public") || newClass.getModifiers().contains("public")) ? 6 : 4;
    }

    private int signatureChangeScore(ParsedMethod oldMethod, ParsedMethod newMethod) {
        if (oldMethod.isPublic() || newMethod.isPublic()) {
            return 9;
        }
        if (oldMethod.isProtected() || newMethod.isProtected()) {
            return 8;
        }
        if (!oldMethod.isPrivate() && !newMethod.isPrivate()) {
            return 7;
        }
        return 5;
    }

    private int methodBodyScore(ParsedMethod oldMethod, ParsedMethod newMethod) {
        if (oldMethod.isPrivate() && newMethod.isPrivate()) {
            return 6;
        }
        return 7;
    }

    private int methodRenameScore(ParsedMethod oldMethod, ParsedMethod newMethod) {
        if (oldMethod.isPublic() || newMethod.isPublic()) {
            return 6;
        }
        if (oldMethod.isProtected() || newMethod.isProtected()) {
            return 5;
        }
        if (!oldMethod.isPrivate() || !newMethod.isPrivate()) {
            return 5;
        }
        return 4;
    }

    private int methodAddRemoveScore(ParsedMethod method) {
        if (method.isPublic()) {
            return 8;
        }
        if (method.isProtected()) {
            return 7;
        }
        if (!method.isPrivate()) {
            return 6;
        }
        return 5;
    }

    private int modifierScore(ParsedMethod oldMethod, ParsedMethod newMethod) {
        return (oldMethod.isPublic() || newMethod.isPublic()) ? 7 : 5;
    }

    private int annotationScore(ParsedMethod oldMethod, ParsedMethod newMethod) {
        int baseScore = (oldMethod.isPublic() || newMethod.isPublic()) ? 6 : 5;
        return Math.max(baseScore, maxAnnotationImpact(oldMethod.getAnnotations(), newMethod.getAnnotations()));
    }

    private int classAnnotationScore(ParsedClass oldClass, ParsedClass newClass) {
        int baseScore = (oldClass.getModifiers().contains("public") || newClass.getModifiers().contains("public")) ? 6 : 5;
        return Math.max(baseScore, maxAnnotationImpact(oldClass.getAnnotations(), newClass.getAnnotations()));
    }

    private int fieldAnnotationScore(ParsedField oldField, ParsedField newField) {
        return Math.max(5, maxAnnotationImpact(oldField.getAnnotations(), newField.getAnnotations()));
    }

    private int maxAnnotationImpact(Set<String> oldAnnotations, Set<String> newAnnotations) {
        Set<String> oldAnnotationKeys = annotationKeys(oldAnnotations);
        Set<String> newAnnotationKeys = annotationKeys(newAnnotations);
        Set<String> changedAnnotations = new TreeSet<>(oldAnnotationKeys);
        changedAnnotations.addAll(newAnnotationKeys);
        changedAnnotations.removeAll(intersection(oldAnnotationKeys, newAnnotationKeys));
        return changedAnnotations.stream()
                .map(annotation -> ANNOTATION_IMPACT_SCORES.getOrDefault(annotation, 0))
                .max(Integer::compareTo)
                .orElse(0);
    }

    private Set<String> annotationKeys(Set<String> annotations) {
        return annotations.stream()
                .map(this::normalizeAnnotationKey)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private String normalizeAnnotationKey(String annotation) {
        String normalized = annotation == null ? "" : annotation.trim();
        if (normalized.startsWith("@")) {
            normalized = normalized.substring(1);
        }
        int parametersIndex = normalized.indexOf('(');
        if (parametersIndex >= 0) {
            normalized = normalized.substring(0, parametersIndex);
        }
        int lastDotIndex = normalized.lastIndexOf('.');
        if (lastDotIndex >= 0) {
            normalized = normalized.substring(lastDotIndex + 1);
        }
        return normalized.toUpperCase();
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static Map<String, Integer> createAnnotationImpactScores() {
        Map<String, Integer> scores = new HashMap<>();

        registerAnnotationScore(scores, 9,
                "Transactional",
                "PreAuthorize",
                "PostAuthorize",
                "Secured",
                "RolesAllowed");
        registerAnnotationScore(scores, 8,
                "RequestMapping",
                "GetMapping",
                "PostMapping",
                "PutMapping",
                "PatchMapping",
                "DeleteMapping");
        registerAnnotationScore(scores, 7,
                "Cacheable",
                "CachePut",
                "CacheEvict",
                "Validated",
                "Valid");

        return scores;
    }

    private static void registerAnnotationScore(Map<String, Integer> scores, int score, String... annotationNames) {
        Arrays.stream(annotationNames)
                .map(String::toUpperCase)
                .forEach(annotationName -> scores.put(annotationName, score));
    }
}

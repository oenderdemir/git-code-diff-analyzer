package com.example.diffanalyzer.service;

import com.example.diffanalyzer.config.AnalysisProperties;
import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.response.CodeChange;
import com.github.gumtreediff.actions.EditScript;
import com.github.gumtreediff.actions.EditScriptGenerator;
import com.github.gumtreediff.actions.SimplifiedChawatheScriptGenerator;
import com.github.gumtreediff.actions.model.Action;
import com.github.gumtreediff.gen.TreeGenerators;
import com.github.gumtreediff.matchers.MappingStore;
import com.github.gumtreediff.matchers.Matcher;
import com.github.gumtreediff.matchers.Matchers;
import com.github.gumtreediff.tree.Tree;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.ThrowStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Runs deeper GumTree-backed method body analysis for meaningful semantic changes.
 */
@Service
@Slf4j
public class GumTreeAnalysisService {

    private final AnalysisProperties analysisProperties;

    public GumTreeAnalysisService(AnalysisProperties analysisProperties) {
        this.analysisProperties = analysisProperties;
    }

    public List<CodeChange> analyzeMethodDiff(String oldCode, String newCode, String methodSignature, Integer javaVersion) {
        List<Action> actions = computeActionsSafely(oldCode, newCode);
        if (actions.isEmpty()) {
            return List.of();
        }

        MethodSnapshot oldSnapshot = buildSnapshot(oldCode, javaVersion);
        MethodSnapshot newSnapshot = buildSnapshot(newCode, javaVersion);

        List<CodeChange> changes = new ArrayList<>();
        Set<ChangeType> emittedTypes = new LinkedHashSet<>();

        compareCountBasedChange(ChangeType.IF_ADDED, ChangeType.IF_REMOVED,
                oldSnapshot.ifStatements(), newSnapshot.ifStatements(), methodSignature, emittedTypes, changes);
        compareCountBasedChange(ChangeType.EXCEPTION_ADDED, ChangeType.EXCEPTION_REMOVED,
                oldSnapshot.throwStatements(), newSnapshot.throwStatements(), methodSignature, emittedTypes, changes);
        compareCountBasedChange(ChangeType.TRY_CATCH_ADDED, ChangeType.TRY_CATCH_REMOVED,
                oldSnapshot.tryCatchBlocks(), newSnapshot.tryCatchBlocks(), methodSignature, emittedTypes, changes);
        compareCountBasedChange(ChangeType.NULL_CHECK_ADDED, ChangeType.NULL_CHECK_REMOVED,
                oldSnapshot.nullChecks(), newSnapshot.nullChecks(), methodSignature, emittedTypes, changes);

        if (!Objects.equals(oldSnapshot.methodCalls(), newSnapshot.methodCalls())
                && hasRelevantAction(actions, "methodcall", "methodinvocation")) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.METHOD_CALL_CHANGED)
                    .target(methodSignature)
                    .oldValue(joinValues(oldSnapshot.methodCalls()))
                    .newValue(joinValues(newSnapshot.methodCalls()))
                    .score(5)
                    .build());
        }

        if (!Objects.equals(oldSnapshot.returnStatements(), newSnapshot.returnStatements())
                && hasRelevantAction(actions, "return")) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.RETURN_STATEMENT_CHANGED)
                    .target(methodSignature)
                    .oldValue(joinValues(oldSnapshot.returnStatements()))
                    .newValue(joinValues(newSnapshot.returnStatements()))
                    .score(5)
                    .build());
        }

        return changes;
    }

    private List<Action> computeActionsSafely(String oldCode, String newCode) {
        try {
            Path oldFile = writeTempJavaFile(oldCode, "old-method");
            Path newFile = writeTempJavaFile(newCode, "new-method");
            try {
                Tree oldTree = TreeGenerators.getInstance().getTree(oldFile.toString()).getRoot();
                Tree newTree = TreeGenerators.getInstance().getTree(newFile.toString()).getRoot();
                Matcher matcher = Matchers.getInstance().getMatcher();
                MappingStore mappings = matcher.match(oldTree, newTree);
                EditScriptGenerator generator = new SimplifiedChawatheScriptGenerator();
                EditScript editScript = generator.computeActions(mappings);
                return editScript.asList();
            } finally {
                Files.deleteIfExists(oldFile);
                Files.deleteIfExists(newFile);
            }
        } catch (Exception exception) {
            log.debug("GumTree analysis failed, skipping advanced actions", exception);
            return List.of();
        }
    }

    private MethodSnapshot buildSnapshot(String methodBody, Integer javaVersion) {
        JavaParser javaParser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(analysisProperties.resolveLanguageLevel(javaVersion)));
        CompilationUnit compilationUnit = javaParser.parse(wrapMethodBody(methodBody))
                .getResult()
                .orElse(null);
        if (compilationUnit == null) {
            return MethodSnapshot.empty();
        }

        MethodDeclaration method = compilationUnit.findFirst(MethodDeclaration.class).orElse(null);
        if (method == null) {
            return MethodSnapshot.empty();
        }

        List<String> ifStatements = method.findAll(IfStmt.class).stream()
                .map(IfStmt::getCondition)
                .map(Object::toString)
                .sorted()
                .toList();
        List<String> throwStatements = method.findAll(ThrowStmt.class).stream()
                .map(Object::toString)
                .sorted()
                .toList();
        List<String> methodCalls = method.findAll(MethodCallExpr.class).stream()
                .map(MethodCallExpr::toString)
                .sorted()
                .toList();
        List<String> nullChecks = method.findAll(IfStmt.class).stream()
                .map(IfStmt::getCondition)
                .map(Object::toString)
                .filter(condition -> condition.contains("null"))
                .sorted()
                .toList();
        List<String> returnStatements = method.findAll(ReturnStmt.class).stream()
                .map(Object::toString)
                .sorted()
                .toList();
        List<String> tryCatchBlocks = method.findAll(TryStmt.class).stream()
                .map(Object::toString)
                .sorted()
                .toList();

        return new MethodSnapshot(ifStatements, throwStatements, methodCalls, nullChecks, returnStatements, tryCatchBlocks);
    }

    private void compareCountBasedChange(
            ChangeType addedType,
            ChangeType removedType,
            List<String> oldValues,
            List<String> newValues,
            String methodSignature,
            Set<ChangeType> emittedTypes,
            List<CodeChange> changes) {
        if (newValues.size() > oldValues.size() && emittedTypes.add(addedType)) {
            changes.add(CodeChange.builder()
                    .type(addedType)
                    .target(methodSignature)
                    .oldValue(null)
                    .newValue(firstNewValue(oldValues, newValues))
                    .score(scoreForType(addedType))
                    .build());
        } else if (oldValues.size() > newValues.size() && emittedTypes.add(removedType)) {
            changes.add(CodeChange.builder()
                    .type(removedType)
                    .target(methodSignature)
                    .oldValue(firstRemovedValue(oldValues, newValues))
                    .newValue(null)
                    .score(scoreForType(removedType))
                    .build());
        }
    }

    private int scoreForType(ChangeType changeType) {
        return switch (changeType) {
            case IF_ADDED, IF_REMOVED, NULL_CHECK_ADDED, NULL_CHECK_REMOVED -> 4;
            case METHOD_CALL_CHANGED, RETURN_STATEMENT_CHANGED, TRY_CATCH_ADDED, TRY_CATCH_REMOVED -> 5;
            case EXCEPTION_ADDED, EXCEPTION_REMOVED -> 6;
            default -> 4;
        };
    }

    private String firstNewValue(List<String> oldValues, List<String> newValues) {
        return newValues.stream()
                .filter(value -> !oldValues.contains(value))
                .findFirst()
                .orElse(newValues.isEmpty() ? null : newValues.get(0));
    }

    private String firstRemovedValue(List<String> oldValues, List<String> newValues) {
        return oldValues.stream()
                .filter(value -> !newValues.contains(value))
                .findFirst()
                .orElse(oldValues.isEmpty() ? null : oldValues.get(0));
    }

    private boolean hasRelevantAction(List<Action> actions, String... fragments) {
        return actions.stream().anyMatch(action -> {
            String combined = (action.toString() + " " + action.getNode()).toLowerCase(Locale.ROOT);
            for (String fragment : fragments) {
                if (combined.contains(fragment)) {
                    return true;
                }
            }
            return false;
        });
    }

    private String joinValues(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.stream().collect(Collectors.joining(" | "));
    }

    private Path writeTempJavaFile(String methodBody, String prefix) throws IOException {
        Path file = Files.createTempFile(prefix, ".java");
        Files.writeString(file, wrapMethodBody(methodBody), StandardCharsets.UTF_8);
        return file;
    }

    private String wrapMethodBody(String methodBody) {
        String body = methodBody == null || methodBody.isBlank() ? "{ }" : methodBody;
        return "class GumTreeWrapper { void analyzedMethod() " + body + " }";
    }
    private record MethodSnapshot(
            List<String> ifStatements,
            List<String> throwStatements,
            List<String> methodCalls,
            List<String> nullChecks,
            List<String> returnStatements,
            List<String> tryCatchBlocks) {

        private static MethodSnapshot empty() {
            return new MethodSnapshot(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
    }
}

package com.example.diffanalyzer.parser;

import com.example.diffanalyzer.config.AnalysisProperties;
import com.example.diffanalyzer.exception.DiffAnalysisException;
import com.example.diffanalyzer.model.internal.ParsedClass;
import com.example.diffanalyzer.model.internal.ParsedField;
import com.example.diffanalyzer.model.internal.ParsedMethod;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.TypeParameter;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Extracts relevant Java structure details from source code using JavaParser.
 */
@Component
@SuppressWarnings("unchecked")
public class JavaStructureExtractor {

    private final AnalysisProperties analysisProperties;

    public JavaStructureExtractor(AnalysisProperties analysisProperties) {
        this.analysisProperties = analysisProperties;
    }

    public List<ParsedClass> extractClasses(String sourceCode, Integer javaVersion) {
        if (sourceCode == null || sourceCode.isBlank()) {
            return List.of();
        }

        CompilationUnit compilationUnit = parse(sourceCode, javaVersion);
        List<TypeDeclaration<?>> types = new ArrayList<>();
        compilationUnit.findAll(TypeDeclaration.class)
                .stream()
                .filter(type -> !type.isAnnotationDeclaration())
                .sorted(Comparator.comparing(TypeDeclaration::getNameAsString))
                .forEach(type -> types.add((TypeDeclaration<?>) type));

        List<ParsedClass> classes = new ArrayList<>();
        for (TypeDeclaration<?> type : types) {
            List<ParsedField> fields = extractFields(type);
            List<ParsedMethod> methods = extractMethods(type);
            classes.add(ParsedClass.builder()
                    .name(type.getNameAsString())
                    .modifiers(extractModifiers(type.getModifiers()))
                    .annotations(extractAnnotations(type.getAnnotations()))
                    .extendsTypes(extractExtendsTypes(type))
                    .implementsTypes(extractImplementsTypes(type))
                    .fields(fields)
                    .methods(methods)
                    .build());
        }
        return classes;
    }

    public List<String> extractImports(String sourceCode, Integer javaVersion) {
        if (sourceCode == null || sourceCode.isBlank()) {
            return List.of();
        }
        return parse(sourceCode, javaVersion)
                .getImports()
                .stream()
                .map(importDeclaration -> importDeclaration.getNameAsString())
                .sorted()
                .toList();
    }

    public String extractPackageName(String sourceCode, Integer javaVersion) {
        if (sourceCode == null || sourceCode.isBlank()) {
            return "";
        }
        return parse(sourceCode, javaVersion)
                .getPackageDeclaration()
                .map(packageDeclaration -> packageDeclaration.getNameAsString())
                .orElse("");
    }

    private CompilationUnit parse(String sourceCode, Integer javaVersion) {
        ParserConfiguration configuration = new ParserConfiguration()
                .setLanguageLevel(analysisProperties.resolveLanguageLevel(javaVersion));
        JavaParser javaParser = new JavaParser(configuration);
        return javaParser.parse(sourceCode)
                .getResult()
                .orElseThrow(() -> new DiffAnalysisException("Failed to parse Java source"));
    }

    private List<ParsedField> extractFields(TypeDeclaration<?> type) {
        List<ParsedField> fields = new ArrayList<>();
        for (FieldDeclaration fieldDeclaration : type.getFields()) {
            Set<String> modifiers = extractModifiers(fieldDeclaration.getModifiers());
            Set<String> annotations = extractAnnotations(fieldDeclaration.getAnnotations());
            fieldDeclaration.getVariables().forEach(variable -> fields.add(ParsedField.builder()
                    .ownerClassName(type.getNameAsString())
                    .name(variable.getNameAsString())
                    .type(normalizeType(variable.getType()))
                    .modifiers(modifiers)
                    .annotations(annotations)
                    .build()));
        }
        return fields.stream()
                .sorted(Comparator.comparing(ParsedField::getName))
                .toList();
    }

    private List<ParsedMethod> extractMethods(TypeDeclaration<?> type) {
        return type.getMethods()
                .stream()
                .map(method -> ParsedMethod.builder()
                        .ownerClassName(type.getNameAsString())
                        .name(method.getNameAsString())
                        .returnType(normalizeType(method.getType()))
                        .parameterTypes(extractParameterTypes(method))
                        .signature(buildSignature(method))
                        .modifiers(extractModifiers(method.getModifiers()))
                        .annotations(extractAnnotations(method.getAnnotations()))
                        .body(method.getBody().map(Object::toString).orElse(""))
                        .startLine(method.getRange().map(range -> range.begin.line).orElse(null))
                        .endLine(method.getRange().map(range -> range.end.line).orElse(null))
                        .build())
                .sorted(Comparator.comparing(ParsedMethod::getSignature))
                .toList();
    }

    private List<String> extractParameterTypes(MethodDeclaration method) {
        return method.getParameters()
                .stream()
                .map(parameter -> normalizeType(parameter.getType()))
                .toList();
    }

    private String buildSignature(MethodDeclaration method) {
        String parameterTypes = extractParameterTypes(method)
                .stream()
                .collect(Collectors.joining(","));
        return method.getNameAsString() + "(" + parameterTypes + "):" + normalizeType(method.getType());
    }

    private Set<String> extractModifiers(NodeList<Modifier> modifiers) {
        return modifiers.stream()
                .map(modifier -> modifier.getKeyword().asString())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Set<String> extractAnnotations(NodeList<AnnotationExpr> annotations) {
        return annotations.stream()
                .map(AnnotationExpr::toString)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Set<String> extractExtendsTypes(TypeDeclaration<?> type) {
        if (!type.isClassOrInterfaceDeclaration()) {
            return Set.of();
        }

        return type.asClassOrInterfaceDeclaration()
                .getExtendedTypes()
                .stream()
                .map(this::normalizeClassOrInterfaceType)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Set<String> extractImplementsTypes(TypeDeclaration<?> type) {
        if (type.isClassOrInterfaceDeclaration()) {
            return type.asClassOrInterfaceDeclaration()
                    .getImplementedTypes()
                    .stream()
                    .map(this::normalizeClassOrInterfaceType)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        return Set.of();
    }

    private String normalizeClassOrInterfaceType(ClassOrInterfaceType type) {
        Map<String, String> typeArguments = new LinkedHashMap<>();
        type.getTypeArguments().ifPresent(arguments -> {
            for (int index = 0; index < arguments.size(); index++) {
                Type argument = arguments.get(index);
                typeArguments.put("arg" + index, normalizeType(argument));
            }
        });

        if (typeArguments.isEmpty()) {
            return type.getNameWithScope();
        }
        return type.getNameWithScope() + "<" + String.join(",", typeArguments.values()) + ">";
    }

    private String normalizeType(Type type) {
        if (type instanceof TypeParameter typeParameter) {
            return typeParameter.getNameAsString();
        }
        return type.asString().replace(" ", "");
    }
}

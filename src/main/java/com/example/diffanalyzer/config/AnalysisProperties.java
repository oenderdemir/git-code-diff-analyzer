package com.example.diffanalyzer.config;

import com.example.diffanalyzer.exception.DiffAnalysisException;
import com.github.javaparser.ParserConfiguration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds application-level defaults for source-code analysis.
 */
@Component
@ConfigurationProperties(prefix = "analysis")
@Getter
@Setter
public class AnalysisProperties {

    private int defaultJavaVersion = 17;
    private int parallelism = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
    private List<String> defaultExcludePathPatterns = new ArrayList<>(List.of(
            "**/generated/**",
            "**/generated-sources/**",
            "**/build/generated/**",
            "**/target/generated-sources/**"
    ));
    private List<String> defaultExcludeFileNamePatterns = new ArrayList<>(List.of(
            "Q*.java",
            "*MapperImpl.java"
    ));

    public int resolveJavaVersion(Integer requestedJavaVersion) {
        int javaVersion = requestedJavaVersion == null ? defaultJavaVersion : requestedJavaVersion;
        validateJavaVersion(javaVersion);
        return javaVersion;
    }

    public List<String> resolveExcludePathPatterns(List<String> requestedPatterns) {
        return normalizePatterns(requestedPatterns, defaultExcludePathPatterns);
    }

    public List<String> resolveExcludeFileNamePatterns(List<String> requestedPatterns) {
        return normalizePatterns(requestedPatterns, defaultExcludeFileNamePatterns);
    }

    public ParserConfiguration.LanguageLevel resolveLanguageLevel(Integer requestedJavaVersion) {
        int javaVersion = resolveJavaVersion(requestedJavaVersion);
        try {
            return ParserConfiguration.LanguageLevel.valueOf("JAVA_" + javaVersion);
        } catch (IllegalArgumentException exception) {
            throw new DiffAnalysisException("Unsupported Java version for analysis: " + javaVersion);
        }
    }

    public int resolveParallelism() {
        if (parallelism < 1) {
            throw new DiffAnalysisException("analysis parallelism must be greater than 0");
        }
        return parallelism;
    }

    private void validateJavaVersion(int javaVersion) {
        if (javaVersion < 8 || javaVersion > 21) {
            throw new DiffAnalysisException("analysis javaVersion must be between 8 and 21");
        }
    }

    private List<String> normalizePatterns(List<String> requestedPatterns, List<String> defaultPatterns) {
        List<String> source = requestedPatterns == null || requestedPatterns.isEmpty()
                ? defaultPatterns
                : requestedPatterns;
        return source.stream()
                .filter(pattern -> pattern != null && !pattern.isBlank())
                .toList();
    }
}

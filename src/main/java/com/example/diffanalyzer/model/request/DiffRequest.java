package com.example.diffanalyzer.model.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * API request payload for repository diff analysis.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiffRequest {

    @NotBlank(message = "repoPath is required")
    @Schema(example = "/Users/test/projects/sample-repo", description = "Absolute path of the local Git repository")
    private String repoPath;

    @NotBlank(message = "oldRevision is required")
    @Schema(example = "a1b2c3d", description = "Old Git revision to compare")
    private String oldRevision;

    @NotBlank(message = "newRevision is required")
    @Schema(example = "e4f5g6h", description = "New Git revision to compare")
    private String newRevision;

    @Schema(example = "8", description = "Java source compatibility level of the analyzed project, for example 8, 11, 17 or 21")
    private Integer javaVersion;

    @Builder.Default
    @Schema(example = "true", description = "Ignores import-only changes in significance calculation")
    private boolean ignoreImports = true;

    @Builder.Default
    @Schema(example = "true", description = "Ignores comments during normalization and comparison")
    private boolean ignoreComments = true;

    @Builder.Default
    @Schema(example = "true", description = "Ignores whitespace-only changes during normalization and comparison")
    private boolean ignoreWhitespace = true;

    @Builder.Default
    @Schema(example = "true", description = "Skips generated source folders such as src/generated and generated-sources")
    private boolean ignoreGeneratedSources = true;

    @Builder.Default
    @Schema(example = "true", description = "Attempts to collapse add/remove pairs into class move or package change events")
    private boolean detectMoves = true;

    @Builder.Default
    @Schema(
            example = "[\"**/src/generated/**\", \"**/generated-sources/**\"]",
            description = "Optional glob patterns for excluding files from analysis")
    private List<String> excludePathPatterns = new ArrayList<>();

    @Builder.Default
    @Schema(
            example = "[\"Q*.java\", \"*MapperImpl.java\"]",
            description = "Optional glob patterns for excluding files by file name")
    private List<String> excludeFileNamePatterns = new ArrayList<>();
}

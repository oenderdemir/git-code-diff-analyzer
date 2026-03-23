package com.example.diffanalyzer.model.response;

import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Contains the analysis outcome for a single Java file.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileDiffResult {

    private String filePath;
    private ImportanceLevel importance;
    private String summaryText;

    @Builder.Default
    private List<CodeChange> changes = new ArrayList<>();
}

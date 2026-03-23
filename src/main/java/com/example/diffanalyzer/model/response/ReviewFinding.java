package com.example.diffanalyzer.model.response;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents one review-oriented finding derived from the diff output.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviewFinding {

    private String filePath;
    private ImportanceLevel importance;
    private String rationale;

    @Builder.Default
    private List<ChangeType> relatedChangeTypes = new ArrayList<>();

    @Builder.Default
    private List<String> targets = new ArrayList<>();
}

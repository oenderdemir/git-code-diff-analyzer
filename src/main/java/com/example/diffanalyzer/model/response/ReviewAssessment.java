package com.example.diffanalyzer.model.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Aggregated review output aligned with the review playbook.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviewAssessment {

    private String generalConclusion;

    @Builder.Default
    private List<ReviewFinding> definitelyCriticalChanges = new ArrayList<>();

    @Builder.Default
    private List<ReviewFinding> potentiallyCriticalChanges = new ArrayList<>();

    @Builder.Default
    private List<ReviewFinding> refactorOrNoiseChanges = new ArrayList<>();

    @Builder.Default
    private List<String> manualValidationPoints = new ArrayList<>();
}

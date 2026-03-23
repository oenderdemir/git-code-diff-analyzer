package com.example.diffanalyzer.model.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Top-level API response for diff analysis.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiffReportResponse {

    private SummaryDto summary;
    private ReviewAssessment reviewAssessment;

    @Builder.Default
    private List<FileDiffResult> files = new ArrayList<>();

    @Builder.Default
    private List<FileDiffResult> highSignalFiles = new ArrayList<>();
}

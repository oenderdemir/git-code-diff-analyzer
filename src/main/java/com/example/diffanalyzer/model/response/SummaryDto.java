package com.example.diffanalyzer.model.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Aggregated summary information for the diff report.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SummaryDto {

    private int totalFiles;
    private int changedFiles;
    private int importantFiles;
    private int criticalFiles;
}

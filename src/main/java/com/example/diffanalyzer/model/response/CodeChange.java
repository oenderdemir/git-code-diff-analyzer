package com.example.diffanalyzer.model.response;

import com.example.diffanalyzer.model.enumtype.ChangeType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents one detected code change in a file.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeChange {

    private ChangeType type;
    private String target;
    private String oldValue;
    private String newValue;
    private Integer oldStartLine;
    private Integer oldEndLine;
    private Integer newStartLine;
    private Integer newEndLine;
    private int score;
}

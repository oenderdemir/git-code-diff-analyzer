package com.example.diffanalyzer.model.internal;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Internal representation of a parsed Java field.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ParsedField {

    private String ownerClassName;
    private String name;
    private String type;

    @Builder.Default
    private Set<String> modifiers = new LinkedHashSet<>();

    @Builder.Default
    private Set<String> annotations = new LinkedHashSet<>();

    public String qualifiedName() {
        return ownerClassName + "." + name;
    }
}

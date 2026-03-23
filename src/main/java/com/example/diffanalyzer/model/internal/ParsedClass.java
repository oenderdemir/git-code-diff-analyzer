package com.example.diffanalyzer.model.internal;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Internal representation of a parsed Java type declaration.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ParsedClass {

    private String name;

    @Builder.Default
    private Set<String> modifiers = new LinkedHashSet<>();

    @Builder.Default
    private Set<String> annotations = new LinkedHashSet<>();

    @Builder.Default
    private Set<String> extendsTypes = new LinkedHashSet<>();

    @Builder.Default
    private Set<String> implementsTypes = new LinkedHashSet<>();

    @Builder.Default
    private List<ParsedField> fields = new ArrayList<>();

    @Builder.Default
    private List<ParsedMethod> methods = new ArrayList<>();
}

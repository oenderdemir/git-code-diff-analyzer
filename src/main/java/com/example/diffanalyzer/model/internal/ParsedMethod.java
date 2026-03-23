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
 * Internal representation of a parsed Java method.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ParsedMethod {

    private String ownerClassName;
    private String name;
    private String returnType;

    @Builder.Default
    private List<String> parameterTypes = new ArrayList<>();

    private String signature;

    @Builder.Default
    private Set<String> modifiers = new LinkedHashSet<>();

    @Builder.Default
    private Set<String> annotations = new LinkedHashSet<>();

    private String body;
    private Integer startLine;
    private Integer endLine;

    public boolean isPublic() {
        return modifiers.contains("public");
    }

    public boolean isProtected() {
        return modifiers.contains("protected");
    }

    public boolean isPrivate() {
        return modifiers.contains("private");
    }
}

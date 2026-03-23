package com.example.diffanalyzer.parser;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Normalizes method bodies before hash-based comparison.
 */
@Component
public class MethodNormalizer {

    private static final Pattern BLOCK_COMMENTS = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern LINE_COMMENTS = Pattern.compile("(?m)//.*?$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    public String normalize(String methodBody, boolean ignoreWhitespace, boolean ignoreComments) {
        if (methodBody == null) {
            return "";
        }

        String normalized = methodBody.replace("\r\n", "\n").replace('\r', '\n');

        if (ignoreComments) {
            normalized = BLOCK_COMMENTS.matcher(normalized).replaceAll("");
            normalized = LINE_COMMENTS.matcher(normalized).replaceAll("");
        }

        if (ignoreWhitespace) {
            normalized = WHITESPACE.matcher(normalized).replaceAll(" ").trim();
        } else {
            normalized = normalized.strip();
        }

        return normalized;
    }
}

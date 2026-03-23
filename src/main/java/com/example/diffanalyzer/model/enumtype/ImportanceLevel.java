package com.example.diffanalyzer.model.enumtype;

/**
 * Represents the importance level of a detected code change.
 */
public enum ImportanceLevel {
    IGNORE(0),
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    CRITICAL(4);

    private final int severity;

    ImportanceLevel(int severity) {
        this.severity = severity;
    }

    public int getSeverity() {
        return severity;
    }

    public static ImportanceLevel fromScore(int score) {
        if (score >= 9) {
            return CRITICAL;
        }
        if (score >= 7) {
            return HIGH;
        }
        if (score >= 4) {
            return MEDIUM;
        }
        if (score >= 1) {
            return LOW;
        }
        return IGNORE;
    }

    public static ImportanceLevel max(ImportanceLevel first, ImportanceLevel second) {
        return first.getSeverity() >= second.getSeverity() ? first : second;
    }
}

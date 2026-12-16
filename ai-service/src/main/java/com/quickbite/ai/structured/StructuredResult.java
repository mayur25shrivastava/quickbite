package com.quickbite.ai.structured;

/** A validated value and where it came from (for the stored analysis). */
public record StructuredResult<T>(T value, int promptVersion, String model) {
}

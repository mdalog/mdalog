package com.mdalog.core.grammar;

/**
 * A line the minter counts as a definition ({@code ^(\| |- )?(\*\*)?<ID>\b}) but the grammar
 * rejected. {@code text} is the line, tabs flattened, truncated to 200 bytes.
 */
public record NearMiss(String id, String file, int line, String text) {
}

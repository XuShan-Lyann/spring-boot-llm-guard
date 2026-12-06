package io.github.llmguard.demo.model;

/**
 * Target Java Record used in the {@code /demo/json-repair} endpoint.
 */
public record MovieReview(String title, int rating, String summary) {}

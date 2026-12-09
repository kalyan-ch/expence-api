package com.expence.expenceApi.model.finance.rest;

import com.expence.expenceApi.model.finance.CategoryKind;

import java.util.UUID;

public record CategoryRuleDTO(UUID id, String pattern, UUID categoryId, String categoryName, CategoryKind categoryKind) {

    /** A saved rule and how many uncategorised transactions it just filed. */
    public record Saved(CategoryRuleDTO rule, int applied) {}

    /** One row of a batch: what it filed, or why it couldn't (then {@code applied} is 0). */
    public record Filed(String pattern, UUID categoryId, int applied, String error) {}
}

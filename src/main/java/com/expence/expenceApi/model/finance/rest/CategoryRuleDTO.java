package com.expence.expenceApi.model.finance.rest;

import com.expence.expenceApi.model.finance.CategoryKind;

import java.util.UUID;

public record CategoryRuleDTO(UUID id, String pattern, UUID categoryId, String categoryName, CategoryKind categoryKind) {

    /** A saved rule and how many uncategorised transactions it just filed. */
    public record Saved(CategoryRuleDTO rule, int applied) {}
}

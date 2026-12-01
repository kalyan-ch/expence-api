package com.expence.expenceApi.model.finance.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** {@code pattern} is a merchant name, or part of one; it is normalised before saving. */
public record CategoryRuleRequest(@NotBlank @Size(max = 100) String pattern, @NotNull UUID categoryId) {}

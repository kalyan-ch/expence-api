package com.expence.expenceApi.model.finance.rest;

import com.expence.expenceApi.model.finance.SubscriptionCycle;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * {@code matchPattern}: merchant words its charges contain (normalised before saving); left out, the name is used.
 * {@code active} false cancels it; {@code cancelledOn} defaults to today.
 */
public record SubscriptionRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal amount,
        @NotNull SubscriptionCycle cycle,
        LocalDate nextRenewal,
        UUID accountId,
        UUID categoryId,
        @Size(max = 100) String matchPattern,
        Boolean active,
        LocalDate cancelledOn,
        @Size(max = 500) String notes) {}

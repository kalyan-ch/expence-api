package com.expence.expenceApi.model.finance.rest;

import com.expence.expenceApi.model.finance.SubscriptionCycle;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * {@code monthlyCost}: the price spread over a month. {@code nextRenewal}: the next one on or after today, from the
 * stored date or else the last charge. {@code lastCharged*}: the newest matching transaction, so a price change shows.
 */
public record SubscriptionDTO(UUID id, String name, BigDecimal amount, SubscriptionCycle cycle, BigDecimal monthlyCost,
                              LocalDate nextRenewal, UUID accountId, String accountName, UUID categoryId, String categoryName,
                              String matchPattern, boolean active, LocalDate cancelledOn, String notes,
                              LocalDate lastChargedOn, BigDecimal lastChargedAmount, int charges) {

    /** A merchant charging on a regular cycle that isn't tracked yet. */
    public record Suggestion(String key, String example, BigDecimal amount, SubscriptionCycle cycle, BigDecimal monthlyCost,
                             LocalDate lastChargedOn, int charges, UUID accountId, String accountName) {}
}

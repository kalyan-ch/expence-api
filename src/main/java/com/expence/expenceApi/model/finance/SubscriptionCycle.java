package com.expence.expenceApi.model.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/** How often a subscription charges, with what that costs per month and when the next charge after a date falls. */
public enum SubscriptionCycle {
	WEEKLY, MONTHLY, QUARTERLY, YEARLY;

	/** The price spread over a month: a year has 52 weeks, so a week is 52/12 of a month. */
	public BigDecimal monthly(BigDecimal amount) {
		return switch (this) {
			case WEEKLY -> amount.multiply(BigDecimal.valueOf(52)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
			case MONTHLY -> amount;
			case QUARTERLY -> amount.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
			case YEARLY -> amount.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
		};
	}

	public LocalDate after(LocalDate date) {
		return switch (this) {
			case WEEKLY -> date.plusWeeks(1);
			case MONTHLY -> date.plusMonths(1);
			case QUARTERLY -> date.plusMonths(3);
			case YEARLY -> date.plusYears(1);
		};
	}

	/** The first renewal on or after {@code today}, counting cycles forward from a known one. */
	public LocalDate onOrAfter(LocalDate known, LocalDate today) {
		LocalDate next = known;
		while (next.isBefore(today)) next = after(next);
		return next;
	}

	/** A typical gap between charges in days, read as a cycle; null if it fits none. */
	public static SubscriptionCycle fromGap(long days) {
		if (days >= 6 && days <= 8) return WEEKLY;
		if (days >= 26 && days <= 35) return MONTHLY;
		if (days >= 84 && days <= 98) return QUARTERLY;
		if (days >= 350 && days <= 380) return YEARLY;
		return null;
	}
}

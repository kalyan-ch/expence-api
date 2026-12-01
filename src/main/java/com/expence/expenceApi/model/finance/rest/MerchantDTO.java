package com.expence.expenceApi.model.finance.rest;

import com.expence.expenceApi.model.finance.TransactionType;

import java.math.BigDecimal;

/**
 * Uncategorised transactions from one merchant: {@code key} is the merchant as a rule would match it,
 * {@code example} a description as the bank wrote it, {@code total} the positive sum. {@code refund}: money in
 * on a credit card, which takes the purchase's expense category.
 */
public record MerchantDTO(String key, String example, TransactionType type, boolean refund, int count, BigDecimal total) {}

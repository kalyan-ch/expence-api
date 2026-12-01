package com.expence.expenceApi.model.finance.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * How to read a statement, sent as multipart form fields beside the file. Column values are header names.
 *
 * <p>The amount comes from one signed {@code amountColumn}, or from separate {@code debitColumn} (money out)
 * and {@code creditColumn} (money in). Bank statements show a purchase as negative; many card statements
 * (Amex, Discover) show it as positive, which {@code invertAmounts} flips.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImportRequest {

    @NotNull
    private UUID accountId;

    @NotBlank
    private String dateColumn;

    @NotBlank
    private String descriptionColumn;

    private String amountColumn;
    private String debitColumn;
    private String creditColumn;

    /** A {@code DateTimeFormatter} pattern such as {@code M/d/yyyy} or {@code yyyy-MM-dd}. */
    @NotBlank
    private String dateFormat;

    private boolean invertAmounts;

    /** The card statement's own category column, optional. Purchases no rule matched are filed by it. */
    private String categoryColumn;

    /** Reads and checks the whole file but saves nothing, so the mapping can be checked first. */
    private boolean dryRun;
}

package com.expence.expenceApi.model.finance.rest;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A duplicate is a skip, not an error: it is already in the ledger, so nothing is lost.
 * An error is a row that couldn't be read; the rest of the file still imports.
 * On a dry run {@code imported} is what would import.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImportResultDTO {

    private int imported;
    private int skipped;
    private List<RowError> errors;

    /** The first 5 rows to import, as read: the check that the sign and date came out right. */
    private List<Row> sample;

    /** {@code row} is 1-based, counting data rows after the header. */
    public record RowError(int row, String message) {}

    /** {@code category} is set when a saved rule matched the row. */
    public record Row(LocalDate date, String description, BigDecimal amount, String category) {}
}

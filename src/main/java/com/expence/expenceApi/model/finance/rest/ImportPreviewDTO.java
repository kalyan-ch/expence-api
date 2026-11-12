package com.expence.expenceApi.model.finance.rest;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** The file's header row and first few data rows, for choosing which column is which. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImportPreviewDTO {

    private List<String> headers;

    /** The first 5 data rows. */
    private List<List<String>> sampleRows;

    /** Data rows in the whole file. */
    private int rowCount;
}

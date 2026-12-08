package com.expence.expenceApi.controller;

import com.expence.expenceApi.model.finance.rest.ImportPreviewDTO;
import com.expence.expenceApi.model.finance.rest.ImportRequest;
import com.expence.expenceApi.model.finance.rest.ImportResultDTO;
import com.expence.expenceApi.service.CsvImportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Statement import: preview the columns, then import (or dry-run) with a column mapping. */
@RestController
@RequestMapping("/api/import")
@RequiredArgsConstructor
public class CsvImportController {

    private final CsvImportService csvImportService;

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportPreviewDTO preview(@RequestPart("file") MultipartFile file) {
        return csvImportService.preview(file);
    }

    @PostMapping(value = "/transactions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResultDTO importTransactions(@RequestPart("file") MultipartFile file, @Valid @ModelAttribute ImportRequest request) {
        return csvImportService.importTransactions(file, request);
    }
}

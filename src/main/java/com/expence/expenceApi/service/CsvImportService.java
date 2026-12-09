package com.expence.expenceApi.service;

import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.Transaction;
import com.expence.expenceApi.model.finance.TransactionType;
import com.expence.expenceApi.model.finance.rest.ImportPreviewDTO;
import com.expence.expenceApi.model.finance.rest.ImportRequest;
import com.expence.expenceApi.model.finance.rest.ImportResultDTO;
import com.expence.expenceApi.model.finance.rest.ImportResultDTO.RowError;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

/** Reads bank and credit card statement CSVs into an account's transactions. */
@Service
@RequiredArgsConstructor
public class CsvImportService {

    private static final int SAMPLE = 5;

    /** Some banks put a summary block above the real header; it is looked for in this many lines. */
    private static final int HEADER_SEARCH = 50;

    private final AccountService accountService;
    private final TransactionRepository transactionRepository;
    private final CategoryRuleService categoryRuleService;

    private record Sheet(List<String> headers, List<List<String>> rows) {}

    private record Columns(int date, int description, int amount, int debit, int credit, int category) {}

    /** Duplicates match on these, with the amount's scale ignored (12.5 and 12.50 are one amount). */
    private record Key(LocalDate date, BigDecimal amount, String description) {}

    public ImportPreviewDTO preview(MultipartFile file) {
        Sheet sheet = read(file);
        return new ImportPreviewDTO(sheet.headers(), sheet.rows().stream().limit(SAMPLE).toList(), sheet.rows().size());
    }

    /**
     * Each row is read on its own and a bad one becomes an error rather than an abort: one bad line
     * shouldn't cost the rest of the file. Rows are categorised by saved rules, then by the card's own category
     * column if there is one; the rest are left for the user.
     */
    @Transactional
    public ImportResultDTO importTransactions(MultipartFile file, ImportRequest request) {
        Account account = accountService.require(request.getAccountId());
        Sheet sheet = read(file);
        Columns columns = columns(sheet.headers(), request);
        DateTimeFormatter dates = formatter(request.getDateFormat());

        List<Transaction> toSave = new ArrayList<>();
        Map<Transaction, String> bankCategories = new IdentityHashMap<>();
        List<RowError> errors = new ArrayList<>();
        Map<Key, Integer> seen = new HashMap<>();
        int skipped = 0;
        for (int i = 0; i < sheet.rows().size(); i++) {
            List<String> row = sheet.rows().get(i);
            if (row.stream().allMatch(String::isBlank)) continue;
            try {
                Transaction t = transaction(row, columns, dates, request.isInvertAmounts(), account);
                // ponytail: one count query per row; statements are a few hundred rows. Batch it if files grow.
                int copy = seen.merge(new Key(t.getOccurredOn(), t.getAmount().stripTrailingZeros(), t.getDescription()), 1, Integer::sum);
                if (copy <= transactionRepository.countByAccountIdAndOccurredOnAndAmountAndDescription(
                        account.getId(), t.getOccurredOn(), t.getAmount(), t.getDescription())) skipped++;
                else {
                    toSave.add(t);
                    if (columns.category() >= 0) bankCategories.put(t, cell(row, columns.category()));
                }
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(i + 1, e.getMessage()));
            }
        }
        // Your rules first, being specific to the merchant; then whatever category the card gave the row.
        categoryRuleService.categorize(toSave);
        categoryRuleService.categorizeByBankCategory(bankCategories);
        if (!request.isDryRun()) transactionRepository.saveAll(toSave);
        return new ImportResultDTO(toSave.size(), skipped, errors, toSave.stream().limit(SAMPLE)
                .map(t -> new ImportResultDTO.Row(t.getOccurredOn(), t.getDescription(), t.getAmount(),
                        t.getCategory() == null ? null : t.getCategory().getName())).toList());
    }

    private static Transaction transaction(List<String> row, Columns c, DateTimeFormatter dates, boolean invert, Account account) {
        String rawDate = cell(row, c.date());
        LocalDate date;
        try {
            date = LocalDate.parse(rawDate, dates);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Date '" + rawDate + "' doesn't match the date format");
        }
        String description = cell(row, c.description());
        if (description.isEmpty()) throw new IllegalArgumentException("Description is blank");
        BigDecimal amount = c.amount() >= 0 ? required(parseAmount(cell(row, c.amount())), "Amount is blank") : debitCredit(row, c);
        if (invert) amount = amount.negate();
        if (amount.signum() == 0) throw new IllegalArgumentException("Amount is zero");
        return Transaction.builder().account(account).amount(amount).occurredOn(date).description(description)
                .type(amount.signum() > 0 ? TransactionType.INCOME : TransactionType.EXPENSE).build();
    }

    /** Money in minus money out. Sizes only: some banks write debits as negative, some don't. */
    private static BigDecimal debitCredit(List<String> row, Columns c) {
        BigDecimal debit = c.debit() >= 0 ? parseAmount(cell(row, c.debit())) : null;
        BigDecimal credit = c.credit() >= 0 ? parseAmount(cell(row, c.credit())) : null;
        if (debit == null && credit == null) throw new IllegalArgumentException("Debit and credit are both blank");
        return (credit == null ? BigDecimal.ZERO : credit.abs()).subtract(debit == null ? BigDecimal.ZERO : debit.abs());
    }

    /** Reads {@code $1,234.56}, {@code -12.00}, {@code 12.00-} and {@code (12.00)}; blank is null. */
    static BigDecimal parseAmount(String raw) {
        String s = raw.replaceAll("[$,\\s]", "");
        if (s.isEmpty()) return null;
        boolean negative = s.startsWith("(") && s.endsWith(")") || s.endsWith("-");
        s = s.replaceAll("^\\((.*)\\)$", "$1").replaceAll("-$", "");
        try {
            BigDecimal amount = new BigDecimal(s);
            return negative ? amount.negate() : amount;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Amount '" + raw + "' isn't a number");
        }
    }

    private static BigDecimal required(BigDecimal value, String message) {
        if (value == null) throw new IllegalArgumentException(message);
        return value;
    }

    private static Columns columns(List<String> headers, ImportRequest r) {
        boolean signed = !isBlank(r.getAmountColumn());
        if (!signed && isBlank(r.getDebitColumn()) && isBlank(r.getCreditColumn())) {
            throw new IllegalArgumentException("Pick an amount column, or debit and credit columns");
        }
        return new Columns(index(headers, r.getDateColumn()), index(headers, r.getDescriptionColumn()),
                signed ? index(headers, r.getAmountColumn()) : -1,
                signed || isBlank(r.getDebitColumn()) ? -1 : index(headers, r.getDebitColumn()),
                signed || isBlank(r.getCreditColumn()) ? -1 : index(headers, r.getCreditColumn()),
                isBlank(r.getCategoryColumn()) ? -1 : index(headers, r.getCategoryColumn()));
    }

    private static int index(List<String> headers, String name) {
        return IntStream.range(0, headers.size()).filter(i -> headers.get(i).equalsIgnoreCase(name.trim())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Column '" + name + "' isn't in the file"));
    }

    private static DateTimeFormatter formatter(String pattern) {
        try {
            return DateTimeFormatter.ofPattern(pattern.trim(), Locale.US);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Date format '" + pattern + "' isn't valid");
        }
    }

    /**
     * The header is the first row as wide as the widest row near the top, counting up to the last filled cell.
     * That skips the summary lines some banks put first (Bank of America) and a byte-order mark from Excel, and
     * the trailing comma on Chase's data rows doesn't make them out-wide the header.
     */
    private static Sheet read(MultipartFile file) {
        String text;
        try {
            text = new String(file.getBytes(), StandardCharsets.UTF_8).replaceFirst("^﻿", "");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<List<String>> records;
        try (var parser = CSVFormat.DEFAULT.builder().setTrim(true).setIgnoreEmptyLines(true).get().parse(new StringReader(text))) {
            records = parser.stream().map(CSVRecord::toList).toList();
        } catch (IOException | UncheckedIOException e) {
            throw new IllegalArgumentException("The file isn't a readable CSV");
        }
        int width = records.stream().limit(HEADER_SEARCH).mapToInt(CsvImportService::filled).max().orElse(0);
        if (width < 2) throw new IllegalArgumentException("The file has no columns to import");
        int header = IntStream.range(0, records.size()).filter(i -> filled(records.get(i)) == width).findFirst().orElseThrow();
        List<String> headers = IntStream.range(0, width)
                .mapToObj(i -> records.get(header).get(i).isBlank() ? "Column " + (i + 1) : records.get(header).get(i)).toList();
        return new Sheet(headers, records.subList(header + 1, records.size()));
    }

    /** Cells up to the last non-blank one. */
    private static int filled(List<String> row) {
        int n = row.size();
        while (n > 0 && row.get(n - 1).isBlank()) n--;
        return n;
    }

    private static String cell(List<String> row, int index) {
        return index < row.size() ? row.get(index).trim() : "";
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}

package com.expence.expenceApi.controller;

import com.expence.expenceApi.AbstractIntegrationTest;
import com.expence.expenceApi.dao.AccountRepository;
import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.AccountType;
import com.expence.expenceApi.model.finance.Transaction;
import com.expence.expenceApi.model.finance.TransactionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Each layout below is a real bank's export: the point is that statements import as the banks write them.
@Transactional
@AutoConfigureMockMvc
class CsvImportControllerTest extends AbstractIntegrationTest {

    private static final String CHASE_CHECKING = """
            Details,Posting Date,Description,Amount,Type,Balance,Check or Slip #
            DEBIT,10/28/2026,"TRADER JOE'S #123",-$54.20,DEBIT_CARD,"2,915.91",
            CREDIT,10/30/2026,ACME CORP PAYROLL,"1,985.72",ACH_CREDIT,"4,901.63",
            DEBIT,11/01/2026,RENT PAYMENT,(2010.82),ACH_DEBIT,"2,890.81",
            """;

    @Autowired MockMvc mockMvc;
    @Autowired AccountRepository accountRepository;
    @Autowired TransactionRepository transactionRepository;

    private Account checking;
    private Account card;

    @BeforeEach
    void accounts() {
        checking = account("Chase", AccountType.CHECKING);
        card = account("Amex", AccountType.CREDIT_CARD);
    }

    private Account account(String name, AccountType type) {
        return accountRepository.save(Account.builder().name(name + " " + UUID.randomUUID()).type(type).openingBalance(BigDecimal.ZERO).build());
    }

    private static MockMultipartFile file(String csv) {
        return new MockMultipartFile("file", "statement.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
    }

    private ResultActions upload(String csv, Account account, Map<String, String> fields) throws Exception {
        var request = multipart("/api/import/transactions").file(file(csv)).param("accountId", account.getId().toString());
        fields.forEach(request::param);
        return mockMvc.perform(request);
    }

    private ResultActions chase(String csv) throws Exception {
        return upload(csv, checking, Map.of("dateColumn", "Posting Date", "descriptionColumn", "Description",
                "amountColumn", "Amount", "dateFormat", "MM/dd/yyyy"));
    }

    private List<Transaction> saved(Account account) {
        return transactionRepository.findAll(Sort.by("occurredOn")).stream().filter(t -> t.getAccount().getId().equals(account.getId())).toList();
    }

    @Test
    void previewFindsTheHeaderBelowABankSummaryAndShowsFiveRows() throws Exception {
        // Bank of America: a summary block, then the real header. Saved from Excel, so it starts with a BOM.
        String csv = "﻿Description,,Summary Amt.\nBeginning balance as of 10/01/2026,,\"1,000.00\"\n\n"
                + "Date,Description,Amount,Running Bal.\n"
                + "10/01/2026,Beginning balance,,1000.00\n10/02/2026,Coffee,-4.50,995.50\n10/03/2026,Gym,-30.00,965.50\n"
                + "10/04/2026,Book,-12.00,953.50\n10/05/2026,Lunch,-9.25,944.25\n10/06/2026,Taxi,-18.00,926.25\n";

        mockMvc.perform(multipart("/api/import/preview").file(file(csv)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headers", contains("Date", "Description", "Amount", "Running Bal.")))
                .andExpect(jsonPath("$.sampleRows", hasSize(5)))
                .andExpect(jsonPath("$.sampleRows[1]", contains("10/02/2026", "Coffee", "-4.50", "995.50")))
                .andExpect(jsonPath("$.rowCount").value(6));
    }

    @Test
    void previewKeepsChasesHeaderThoughEveryDataRowEndsInAnExtraComma() throws Exception {
        // As Chase exports checking: an empty "Check or Slip #" and then a trailing comma, one field wider than the header.
        String csv = "Details,Posting Date,Description,Amount,Type,Balance,Check or Slip #\n"
                + "DEBIT,11/28/2026,\"TRADER JOE'S #123\",-54.20,DEBIT_CARD,2915.91,,\n"
                + "CREDIT,11/30/2026,ACME CORP PAYROLL,1985.72,ACH_CREDIT,4901.63,,\n";

        mockMvc.perform(multipart("/api/import/preview").file(file(csv)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headers", contains("Details", "Posting Date", "Description", "Amount", "Type", "Balance", "Check or Slip #")))
                .andExpect(jsonPath("$.rowCount").value(2));
        chase(csv).andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.errors", hasSize(0)));
    }

    @Test
    void aBankStatementImportsWithItsSignsAndOnlyKnownMerchantsGetACategory() throws Exception {
        chase(CHASE_CHECKING).andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(3))
                .andExpect(jsonPath("$.skipped").value(0))
                .andExpect(jsonPath("$.errors", hasSize(0)));

        assertThat(saved(checking)).extracting(Transaction::getOccurredOn, Transaction::getDescription, t -> t.getAmount().stripTrailingZeros(), Transaction::getType)
                .containsExactly(
                        tuple(LocalDate.of(2026, 10, 28), "TRADER JOE'S #123", new BigDecimal("-54.2"), TransactionType.EXPENSE),
                        tuple(LocalDate.of(2026, 10, 30), "ACME CORP PAYROLL", new BigDecimal("1985.72"), TransactionType.INCOME),
                        tuple(LocalDate.of(2026, 11, 1), "RENT PAYMENT", new BigDecimal("-2010.82"), TransactionType.EXPENSE));
        // Trader Joe's is a starter rule; the payroll and rent rows are left for the user.
        assertThat(saved(checking)).extracting(t -> t.getCategory() == null ? null : t.getCategory().getName())
                .containsExactly("Groceries", null, null);
    }

    @Test
    void importingTheSameStatementTwiceSkipsEveryRow() throws Exception {
        chase(CHASE_CHECKING);

        chase(CHASE_CHECKING).andExpect(jsonPath("$.imported").value(0)).andExpect(jsonPath("$.skipped").value(3));
        assertThat(saved(checking)).hasSize(3);
    }

    @Test
    void twoIdenticalPurchasesOnOneDayBothImportOnce() throws Exception {
        String csv = "Details,Posting Date,Description,Amount\nDEBIT,10/28/2026,COFFEE,-4.50\nDEBIT,10/28/2026,COFFEE,-4.5\n";

        chase(csv).andExpect(jsonPath("$.imported").value(2));
        // A newer statement overlapping the old one: the two coffees are already there, the new row isn't.
        chase(csv + "DEBIT,10/29/2026,COFFEE,-4.50\n").andExpect(jsonPath("$.imported").value(1)).andExpect(jsonPath("$.skipped").value(2));
    }

    @Test
    void badRowsAreReportedAndTheRestStillImports() throws Exception {
        String csv = "Details,Posting Date,Description,Amount\n"
                + "DEBIT,10/28/2026,COFFEE,-4.50\nDEBIT,28 Oct,LUNCH,-9.00\nDEBIT,10/29/2026,REFUND,0.00\nDEBIT,10/30/2026,TAXI,abc\n";

        chase(csv).andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.errors[*].row", contains(2, 3, 4)))
                .andExpect(jsonPath("$.errors[0].message").value("Date '28 Oct' doesn't match the date format"))
                .andExpect(jsonPath("$.errors[1].message").value("Amount is zero"))
                .andExpect(jsonPath("$.errors[2].message").value("Amount 'abc' isn't a number"));
        assertThat(saved(checking)).hasSize(1);
    }

    @Test
    void aCardStatementThatShowsChargesAsPositiveIsFlipped() throws Exception {
        String amex = "Date,Description,Amount\n11/02/26,WHOLE FOODS,86.40\n11/03/26,AUTOPAY PAYMENT - THANK YOU,-433.14\n";

        upload(amex, card, Map.of("dateColumn", "Date", "descriptionColumn", "Description", "amountColumn", "Amount",
                "dateFormat", "MM/dd/yy", "invertAmounts", "true")).andExpect(jsonPath("$.imported").value(2));

        assertThat(saved(card)).extracting(Transaction::getDescription, Transaction::getType)
                .containsExactly(tuple("WHOLE FOODS", TransactionType.EXPENSE), tuple("AUTOPAY PAYMENT - THANK YOU", TransactionType.INCOME));
    }

    @Test
    void separateDebitAndCreditColumnsAreCombined() throws Exception {
        String citi = "Status,Date,Description,Debit,Credit\nCleared,11/02/2026,NETFLIX,15.49,\nCleared,11/03/2026,PAYMENT THANK YOU,,-255.29\n";

        upload(citi, card, Map.of("dateColumn", "Date", "descriptionColumn", "Description", "debitColumn", "Debit",
                "creditColumn", "Credit", "dateFormat", "M/d/yyyy")).andExpect(jsonPath("$.imported").value(2));

        assertThat(saved(card)).extracting(t -> t.getAmount().stripTrailingZeros())
                .containsExactly(new BigDecimal("-15.49"), new BigDecimal("255.29"));
    }

    @Test
    void aDryRunReportsWhatWouldImportAndSavesNothing() throws Exception {
        upload(CHASE_CHECKING, checking, Map.of("dateColumn", "Posting Date", "descriptionColumn", "Description",
                "amountColumn", "Amount", "dateFormat", "MM/dd/yyyy", "dryRun", "true"))
                .andExpect(jsonPath("$.imported").value(3))
                .andExpect(jsonPath("$.sample[0].date").value("2026-10-28"))
                .andExpect(jsonPath("$.sample[0].amount").value(-54.20));

        assertThat(saved(checking)).isEmpty();
    }

    @Test
    void aColumnNotInTheFileIs400AndAnUnknownAccount404() throws Exception {
        upload(CHASE_CHECKING, checking, Map.of("dateColumn", "Date", "descriptionColumn", "Description",
                "amountColumn", "Amount", "dateFormat", "MM/dd/yyyy"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Column 'Date' isn't in the file"));

        upload(CHASE_CHECKING, checking, Map.of("dateColumn", "Posting Date", "descriptionColumn", "Description", "dateFormat", "MM/dd/yyyy"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Pick an amount column, or debit and credit columns"));

        mockMvc.perform(multipart("/api/import/transactions").file(file(CHASE_CHECKING)).param("accountId", UUID.randomUUID().toString())
                        .param("dateColumn", "Posting Date").param("descriptionColumn", "Description").param("amountColumn", "Amount")
                        .param("dateFormat", "MM/dd/yyyy"))
                .andExpect(status().isNotFound());
    }
}

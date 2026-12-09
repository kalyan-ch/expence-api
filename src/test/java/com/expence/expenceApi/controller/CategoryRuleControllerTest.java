package com.expence.expenceApi.controller;

import com.expence.expenceApi.AbstractIntegrationTest;
import com.expence.expenceApi.dao.AccountRepository;
import com.expence.expenceApi.dao.CategoryRepository;
import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.AccountType;
import com.expence.expenceApi.model.finance.Category;
import com.expence.expenceApi.model.finance.CategoryKind;
import com.expence.expenceApi.model.finance.Transaction;
import com.expence.expenceApi.model.finance.TransactionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Merchants are made-up words (zephyrmart) and dates are in 2031, so other suites' rows never match.
@Transactional
@AutoConfigureMockMvc
class CategoryRuleControllerTest extends AbstractIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired AccountRepository accountRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired TransactionRepository transactionRepository;

    private Account checking;
    private Category groceries;
    private Category bonus;

    @BeforeEach
    void setUp() {
        checking = accountRepository.save(Account.builder().name("Checking " + UUID.randomUUID())
                .type(AccountType.CHECKING).openingBalance(BigDecimal.ZERO).build());
        groceries = categoryRepository.save(Category.builder().name("Food " + UUID.randomUUID()).kind(CategoryKind.EXPENSE).build());
        bonus = categoryRepository.save(Category.builder().name("Bonus " + UUID.randomUUID()).kind(CategoryKind.INCOME).build());
    }

    private Transaction spend(String description, String amount, int day) {
        BigDecimal value = new BigDecimal(amount);
        return transactionRepository.save(Transaction.builder().account(checking).description(description).amount(value)
                .type(value.signum() > 0 ? TransactionType.INCOME : TransactionType.EXPENSE).occurredOn(LocalDate.of(2031, 3, day)).build());
    }

    private ResultActions rule(String pattern, Category category) throws Exception {
        return mockMvc.perform(post("/api/category-rules").contentType("application/json")
                .content("{\"pattern\": \"" + pattern + "\", \"categoryId\": \"" + category.getId() + "\"}"));
    }

    @Test
    void uncategorisedPurchasesAreGroupedByMerchantIgnoringStoreNumbers() throws Exception {
        spend("ZEPHYRMART #123 BOSTON MA", "-40.00", 1);
        spend("Zephyrmart 456", "-20.00", 2);
        spend("ZEPHYRMART REFUND", "15.00", 3);

        String group = "$[?(@.key == 'zephyrmart boston ma' || @.key == 'zephyrmart' || @.key == 'zephyrmart refund')]";
        mockMvc.perform(get("/api/category-rules/merchants"))
                .andExpect(jsonPath(group + ".key", contains("zephyrmart boston ma", "zephyrmart", "zephyrmart refund")))
                .andExpect(jsonPath(group + ".type", contains("EXPENSE", "EXPENSE", "INCOME")));
    }

    @Test
    void aRuleFilesEveryMatchingPurchaseOfItsDirectionAndTheMerchantLeavesTheList() throws Exception {
        Transaction first = spend("ZEPHYRMART #123 BOSTON MA", "-40.00", 1);
        Transaction second = spend("Zephyrmart 456", "-20.00", 2);
        Transaction refund = spend("ZEPHYRMART REFUND", "15.00", 3);

        rule("  Zephyrmart #9 ", groceries).andExpect(status().isOk())
                .andExpect(jsonPath("$.rule.pattern").value("zephyrmart"))
                .andExpect(jsonPath("$.applied").value(2));

        assertThat(first.getCategory()).isEqualTo(groceries);
        assertThat(second.getCategory()).isEqualTo(groceries);
        // Money in can't take an expense category, so the refund waits for its own rule.
        assertThat(refund.getCategory()).isNull();
        mockMvc.perform(get("/api/category-rules/merchants")).andExpect(jsonPath("$[?(@.key =~ /zephyrmart.*/)].type", contains("INCOME")));

        rule("zephyrmart", bonus).andExpect(jsonPath("$.applied").value(1));
        mockMvc.perform(get("/api/category-rules")).andExpect(jsonPath("$[?(@.pattern == 'zephyrmart')].categoryName", contains(bonus.getName())));
    }

    @Test
    void aBatchFilesEveryGoodRowAndReportsTheBadOne() throws Exception {
        Transaction a = spend("ZEPHYRMART #1", "-10.00", 10);
        Transaction b = spend("QUIXOTIC BISTRO", "-20.00", 10);
        Category dining = categoryRepository.save(Category.builder().name("Eats " + UUID.randomUUID()).kind(CategoryKind.EXPENSE).build());
        String body = "[{\"pattern\":\"zephyrmart\",\"categoryId\":\"" + groceries.getId() + "\"},"
                + "{\"pattern\":\"#123\",\"categoryId\":\"" + groceries.getId() + "\"},"
                + "{\"pattern\":\"quixotic bistro\",\"categoryId\":\"" + dining.getId() + "\"}]";

        mockMvc.perform(post("/api/category-rules/batch").contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].applied").value(1))
                .andExpect(jsonPath("$[0].error").doesNotExist())
                .andExpect(jsonPath("$[1].error").value("A rule needs a merchant name with letters in it"))
                .andExpect(jsonPath("$[2].error").doesNotExist());

        assertThat(a.getCategory()).isEqualTo(groceries);
        assertThat(b.getCategory()).isEqualTo(dining);
    }

    @Test
    void transfersWithDifferentReferenceCodesAreOneMerchant() throws Exception {
        // Each transfer carries its own code: "AE8A6" used to leave "ae" behind and split the group.
        spend("ZPHRSEND* AE8A6 ZEPHYRSEND.COM WA   03/26", "-200.00", 6);
        spend("ZPHRSEND* F5C67 ZEPHYRSEND.COM WA   08/24", "-150.00", 7);

        mockMvc.perform(get("/api/category-rules/merchants"))
                .andExpect(jsonPath("$[?(@.key == 'zphrsend zephyrsend com')].count", contains(2)));
    }

    @Test
    void theLongestMatchingRuleWinsAndDeletingARuleKeepsWhatItFiled() throws Exception {
        rule("zephyrmart", groceries);
        rule("zephyrmart gas", bonus);
        Category fuel = categoryRepository.save(Category.builder().name("Fuel " + UUID.randomUUID()).kind(CategoryKind.EXPENSE).build());
        String saved = rule("zephyrmart gas", fuel).andReturn().getResponse().getContentAsString();
        Transaction gas = spend("ZEPHYRMART GAS 0042", "-30.00", 4);
        Transaction store = spend("ZEPHYRMART #7", "-12.00", 4);

        rule("zephyrmart gas", fuel).andExpect(jsonPath("$.applied").value(1));
        rule("zephyrmart", groceries).andExpect(jsonPath("$.applied").value(1));
        assertThat(gas.getCategory()).isEqualTo(fuel);
        assertThat(store.getCategory()).isEqualTo(groceries);

        String id = com.jayway.jsonpath.JsonPath.read(saved, "$.rule.id");
        mockMvc.perform(delete("/api/category-rules/" + id)).andExpect(status().isNoContent());
        assertThat(gas.getCategory()).isEqualTo(fuel);
    }

    @Test
    void importedRowsAreFiledBySavedRulesAndCardPaymentsStayOutOfReports() throws Exception {
        rule("zephyrmart", groceries);
        String csv = "Date,Description,Amount\n03/05/2031,ZEPHYRMART #88,-25.00\n03/06/2031,CHASE CREDIT CRD AUTOPAY,-500.00\n03/07/2031,QUIXOTIC BISTRO,-8.50\n";

        mockMvc.perform(multipart("/api/import/transactions")
                        .file(new MockMultipartFile("file", "s.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .param("accountId", checking.getId().toString()).param("dateColumn", "Date").param("descriptionColumn", "Description")
                        .param("amountColumn", "Amount").param("dateFormat", "MM/dd/yyyy"))
                .andExpect(jsonPath("$.imported").value(3))
                .andExpect(jsonPath("$.sample[*].category", contains(groceries.getName(), "Card payment", null)));

        // The card payment is the same money as the card's purchases, so spending leaves it out.
        mockMvc.perform(get("/api/reports/by-category").param("from", "2031-03-01").param("to", "2031-03-31").param("kind", "EXPENSE"))
                .andExpect(jsonPath("$[*].categoryName", contains(groceries.getName(), "Uncategorized")))
                .andExpect(jsonPath("$[1].categoryId").doesNotExist())
                .andExpect(jsonPath("$[1].total").value(8.5));
        mockMvc.perform(get("/api/reports/summary").param("month", "2031-03"))
                .andExpect(jsonPath("$.expenses").value(33.5));
        mockMvc.perform(get("/api/transactions").param("from", "2031-03-01").param("to", "2031-03-31").param("uncategorized", "true"))
                .andExpect(jsonPath("$.content[*].description", contains("QUIXOTIC BISTRO")));
    }

    @Test
    void aCardStatementsOwnCategoryFilesWhatNoRuleMatched() throws Exception {
        rule("zephyrmart", groceries);
        // Chase card layout: purchases negative, a Category column.
        String csv = "Transaction Date,Post Date,Description,Category,Type,Amount\n"
                + "03/01/2031,03/02/2031,QUIXOTIC BISTRO,Food & Drink,Sale,-30.00\n"
                + "03/02/2031,03/03/2031,ZEPHYRMART,Shopping,Sale,-20.00\n"
                + "03/03/2031,03/04/2031,NIMBUS FLORIST,Gifts & Donations,Sale,-15.00\n"
                + "03/04/2031,03/05/2031,FERNWOOD GROCER,Groceries,Sale,-12.00\n"
                + "03/05/2031,03/05/2031,Payment Thank You,,Payment,500.00\n"
                + "03/06/2031,03/06/2031,QUIXOTIC BISTRO,Food & Drink,Return,8.00\n";

        mockMvc.perform(multipart("/api/import/transactions")
                        .file(new MockMultipartFile("file", "s.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .param("accountId", checking.getId().toString()).param("dateColumn", "Transaction Date").param("descriptionColumn", "Description")
                        .param("amountColumn", "Amount").param("categoryColumn", "Category").param("dateFormat", "MM/dd/yyyy"))
                .andExpect(jsonPath("$.imported").value(6));

        // The card's word maps to a default; your own rule beats the card; an exact category name is used as is;
        // money in other than a card payment is left alone.
        assertThat(transactionRepository.findAll().stream().filter(t -> t.getAccount().getId().equals(checking.getId()))
                .map(t -> t.getDescription() + "=" + (t.getCategory() == null ? null : t.getCategory().getName())).toList())
                .containsExactlyInAnyOrder("QUIXOTIC BISTRO=Dining", "ZEPHYRMART=" + groceries.getName(), "NIMBUS FLORIST=null",
                        "FERNWOOD GROCER=Groceries", "Payment Thank You=Card payment", "QUIXOTIC BISTRO=null");
    }

    @Test
    void starterRulesFileCommonMerchantsAndTheLongestMatchWins() throws Exception {
        Transaction eats = spend("UBER *EATS 8005928996", "-24.10", 8);
        Transaction trip = spend("UBER *TRIP HELP.UBER.COM", "-13.00", 8);
        Transaction misc = spend("NIMBUS FLORIST", "-15.00", 8);

        mockMvc.perform(post("/api/category-rules/apply")).andExpect(jsonPath("$.applied").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));

        assertThat(eats.getCategory().getName()).isEqualTo("Dining");
        assertThat(trip.getCategory().getName()).isEqualTo("Transport");
        assertThat(misc.getCategory()).isNull();
    }

    @Test
    void brokerageTransfersGoToSavingsAndSoftwareToUtilities() throws Exception {
        Transaction invest = spend("VANGUARD BUY INVESTMENT PPD ID: 1234", "-500.00", 9);
        Transaction ai = spend("OPENAI *CHATGPT SUBSCR", "-20.00", 9);
        Transaction back = spend("ROBINHOOD FUNDS WITHDRAWAL", "300.00", 9);

        mockMvc.perform(post("/api/category-rules/apply")).andExpect(status().isOk());

        assertThat(invest.getCategory().getName()).isEqualTo("Savings");
        assertThat(ai.getCategory().getName()).isEqualTo("Utilities");
        assertThat(back.getCategory()).isNull();
    }

    private Transaction on(Account account, String description, String amount) {
        BigDecimal value = new BigDecimal(amount);
        return transactionRepository.save(Transaction.builder().account(account).description(description).amount(value)
                .type(value.signum() > 0 ? TransactionType.INCOME : TransactionType.EXPENSE).occurredOn(LocalDate.of(2031, 4, 10)).build());
    }

    @Test
    void aCardRefundTakesThePurchasesCategoryButAPaycheckNeverDoes() throws Exception {
        Account card = accountRepository.save(Account.builder().name("Card " + UUID.randomUUID())
                .type(AccountType.CREDIT_CARD).openingBalance(BigDecimal.ZERO).build());
        Transaction refund = on(card, "ZEPHYRMART RETURN", "40.00");
        Transaction pay = on(checking, "ZEPHYRMART CORP PAYROLL", "2000.00");

        mockMvc.perform(get("/api/category-rules/merchants"))
                .andExpect(jsonPath("$[?(@.key == 'zephyrmart return')].refund", contains(true)))
                .andExpect(jsonPath("$[?(@.key == 'zephyrmart corp payroll')].refund", contains(false)));

        rule("zephyrmart", groceries).andExpect(jsonPath("$.applied").value(1));
        assertThat(refund.getCategory()).isEqualTo(groceries);
        assertThat(pay.getCategory()).isNull();
    }

    @Test
    void refundsNetAgainstSpendingAndNeverCountAsIncome() throws Exception {
        Account card = accountRepository.save(Account.builder().name("Card " + UUID.randomUUID())
                .type(AccountType.CREDIT_CARD).openingBalance(BigDecimal.ZERO).build());
        rule("zephyrmart", groceries);
        on(card, "ZEPHYRMART", "-100.00");
        on(card, "ZEPHYRMART RETURN", "40.00");
        on(card, "QUIXOTIC BISTRO", "-30.00");
        on(card, "QUIXOTIC BISTRO CREDIT", "5.00");
        on(checking, "QUIXOTIC PAYROLL", "1000.00");
        mockMvc.perform(post("/api/category-rules/apply"));

        // Groceries: 100 bought, 40 back. Uncategorised: 30 spent, 5 refunded on the card.
        mockMvc.perform(get("/api/reports/by-category").param("from", "2031-04-01").param("to", "2031-04-30").param("kind", "EXPENSE"))
                .andExpect(jsonPath("$[*].categoryName", contains(groceries.getName(), "Uncategorized")))
                .andExpect(jsonPath("$[*].total", contains(60.0, 25.0)));
        mockMvc.perform(get("/api/reports/summary").param("month", "2031-04"))
                .andExpect(jsonPath("$.expenses").value(85))
                .andExpect(jsonPath("$.income").value(1000));
        mockMvc.perform(get("/api/reports/by-category").param("from", "2031-04-01").param("to", "2031-04-30").param("kind", "INCOME"))
                .andExpect(jsonPath("$[*].total", contains(1000.0)));
    }

    @Test
    void transactionsCanBeSearchedByDescriptionIgnoringCase() throws Exception {
        spend("ZEPHYRMART #123", "-40.00", 1);
        spend("Zephyrmart online", "-20.00", 2);
        spend("50% OFF ZEPHYRMART", "-5.00", 3);
        spend("QUIXOTIC 500 CLUB", "-9.00", 3);

        mockMvc.perform(get("/api/transactions").param("from", "2031-03-01").param("to", "2031-03-31").param("q", "zephyrMART"))
                .andExpect(jsonPath("$.content[*].description", org.hamcrest.Matchers.containsInAnyOrder("ZEPHYRMART #123", "Zephyrmart online", "50% OFF ZEPHYRMART")));
        // A typed % is a percent sign, not a wildcard.
        mockMvc.perform(get("/api/transactions").param("from", "2031-03-01").param("to", "2031-03-31").param("q", "50%"))
                .andExpect(jsonPath("$.content[*].description", contains("50% OFF ZEPHYRMART")));
    }

    @Test
    void aPatternWithNoLettersIs400() throws Exception {
        rule("#123", groceries).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A rule needs a merchant name with letters in it"));
        mockMvc.perform(get("/api/category-rules")).andExpect(jsonPath("$[?(@.pattern == '')]", empty()));
    }
}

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Charges are dated back from today, since that's the window subscriptions read. Merchants are made-up words.
@Transactional
@AutoConfigureMockMvc
class SubscriptionControllerTest extends AbstractIntegrationTest {

    private static final LocalDate TODAY = LocalDate.now();

    @Autowired MockMvc mockMvc;
    @Autowired AccountRepository accountRepository;
    @Autowired TransactionRepository transactionRepository;

    private Account card;

    @BeforeEach
    void setUp() {
        card = accountRepository.save(Account.builder().name("Card " + UUID.randomUUID())
                .type(AccountType.CREDIT_CARD).openingBalance(BigDecimal.ZERO).build());
    }

    private void charge(String description, String amount, LocalDate on) {
        transactionRepository.save(Transaction.builder().account(card).description(description).amount(new BigDecimal(amount).negate())
                .type(TransactionType.EXPENSE).occurredOn(on).build());
    }

    private ResultActions save(String json) throws Exception {
        return mockMvc.perform(post("/api/subscriptions").contentType("application/json").content(json));
    }

    private String sub(String name, String amount, String cycle, String extra) {
        return "{\"name\": \"" + name + "\", \"amount\": " + amount + ", \"cycle\": \"" + cycle + "\"" + extra + "}";
    }

    @Test
    void aSubscriptionShowsItsMonthlyCostAndMatchesChargesByName() throws Exception {
        save(sub("Zephyrflix", "17.99", "MONTHLY", ", \"accountId\": \"" + card.getId() + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.matchPattern").value("zephyrflix"))
                .andExpect(jsonPath("$.monthlyCost").value(17.99))
                .andExpect(jsonPath("$.accountName").value(card.getName()));
        save(sub("Quixotic Cloud", "120", "YEARLY", "")).andExpect(jsonPath("$.monthlyCost").value(10.0));
        save(sub("Nimbus Box", "10", "WEEKLY", "")).andExpect(jsonPath("$.monthlyCost").value(43.33));
    }

    @Test
    void theLastChargeShowsAPriceChangeAndSetsTheNextRenewal() throws Exception {
        LocalDate last = TODAY.minusDays(10);
        charge("ZEPHYRFLIX.COM 866-579", "15.49", last.minusMonths(2));
        charge("ZEPHYRFLIX.COM 866-579", "15.49", last.minusMonths(1));
        charge("ZEPHYRFLIX.COM 866-579", "17.99", last);

        save(sub("Zephyrflix", "15.49", "MONTHLY", ""))
                .andExpect(jsonPath("$.lastChargedOn").value(last.toString()))
                .andExpect(jsonPath("$.lastChargedAmount").value(17.99))
                .andExpect(jsonPath("$.charges").value(3))
                .andExpect(jsonPath("$.nextRenewal").value(last.plusMonths(1).toString()));
    }

    @Test
    void aPastRenewalDateRollsForwardAndCancellingClearsIt() throws Exception {
        LocalDate known = TODAY.minusYears(2).plusDays(3);
        String id = com.jayway.jsonpath.JsonPath.read(save(sub("Quixotic Cloud", "120", "YEARLY", ", \"nextRenewal\": \"" + known + "\""))
                .andExpect(jsonPath("$.nextRenewal").value(known.plusYears(2).toString()))
                .andReturn().getResponse().getContentAsString(), "$.id");

        mockMvc.perform(put("/api/subscriptions/" + id).contentType("application/json").content(sub("Quixotic Cloud", "120", "YEARLY", ", \"active\": false")))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.cancelledOn").value(TODAY.toString()))
                .andExpect(jsonPath("$.nextRenewal").doesNotExist());
    }

    @Test
    void aMerchantChargingOnARhythmIsSuggestedUntilTrackedOrDismissed() throws Exception {
        for (int i = 0; i < 4; i++) charge("ZEPHYRFLIX.COM", "15.49", TODAY.minusMonths(i).minusDays(2));
        // Irregular gaps and amounts: shopping, not a subscription.
        charge("QUIXOTIC MART", "40.00", TODAY.minusDays(3));
        charge("QUIXOTIC MART", "12.00", TODAY.minusDays(9));
        charge("QUIXOTIC MART", "75.00", TODAY.minusDays(40));
        // Yearly: two charges a year apart are enough.
        charge("NIMBUS CLOUD STORAGE", "99.00", TODAY.minusDays(20));
        charge("NIMBUS CLOUD STORAGE", "99.00", TODAY.minusDays(20).minusYears(1));

        String ours = "$[?(@.key == 'zephyrflix com' || @.key == 'quixotic mart' || @.key == 'nimbus cloud storage')]";
        mockMvc.perform(get("/api/subscriptions/suggestions"))
                .andExpect(jsonPath(ours + ".key", contains("zephyrflix com", "nimbus cloud storage")))
                .andExpect(jsonPath(ours + ".cycle", contains("MONTHLY", "YEARLY")))
                .andExpect(jsonPath(ours + ".accountName", contains(card.getName(), card.getName())));

        save(sub("Zephyrflix", "15.49", "MONTHLY", ""));
        mockMvc.perform(post("/api/subscriptions/suggestions/dismiss").contentType("application/json").content("{\"key\": \"nimbus cloud storage\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/subscriptions/suggestions")).andExpect(jsonPath(ours, empty()));
    }

    @Test
    void namesAreUnique() throws Exception {
        save(sub("Zephyrflix", "15.49", "MONTHLY", ""));
        save(sub("zephyrflix", "15.49", "MONTHLY", "")).andExpect(status().isConflict());
    }
}

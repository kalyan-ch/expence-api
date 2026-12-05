package com.expence.expenceApi.controller;

import com.expence.expenceApi.AbstractIntegrationTest;
import com.expence.expenceApi.dao.AccountRepository;
import com.expence.expenceApi.dao.MonthBalanceRepository;
import com.expence.expenceApi.dao.PlanMonthRepository;
import com.expence.expenceApi.dao.RecurringItemRepository;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.AccountType;
import com.expence.expenceApi.model.finance.ItemFrequency;
import com.expence.expenceApi.model.finance.ItemKind;
import com.expence.expenceApi.model.finance.MonthBalance;
import com.expence.expenceApi.model.finance.RecurringItem;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Rolled back so plan rows never block other suites from deleting accounts.
// The numbers are the October 2026 sheet, so the sheet itself is the check.
@Transactional
@AutoConfigureMockMvc
class MonthControllerTest extends AbstractIntegrationTest {

    private static final String RENT = "$.items[?(@.name == 'Rent')]";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired AccountRepository accountRepository;
    @Autowired RecurringItemRepository recurringItemRepository;
    @Autowired PlanMonthRepository planMonthRepository;
    @Autowired MonthBalanceRepository monthBalanceRepository;

    private Account chase;
    private Account dcu;
    private int order;

    @BeforeEach
    void seedSheet() {
        chase = account("Chase");
        dcu = account("DCU");
        bill("Rent", ItemKind.EXPENSE, chase, "2010.82", 1);
        bill("India", ItemKind.EXPENSE, chase, null, null);
        bill("Citi", ItemKind.SAVINGS, chase, null, null);
        bill("Amex Card", ItemKind.CARD_PAYMENT, dcu, "433.14", 27);
        bill("Sapphire Card", ItemKind.CARD_PAYMENT, chase, "159.15", 5);
        bill("Freedom Card", ItemKind.CARD_PAYMENT, chase, "255.29", 22);
        bill("Platinum Card", ItemKind.CARD_PAYMENT, dcu, "395.07", 16);
        bill("Car", ItemKind.EXPENSE, dcu, "379.81", 10);
        for (Account a : new Account[] {chase, dcu}) {
            bill("Salary 1 " + a.getName(), ItemKind.INCOME, a, "1985.72", null);
            bill("Salary 2 " + a.getName(), ItemKind.INCOME, a, "1985.72", null);
        }
    }

    private Account account(String name) {
        return accountRepository.save(Account.builder()
                .name(name + " " + UUID.randomUUID()).type(AccountType.CHECKING).openingBalance(BigDecimal.ZERO).paymentAccount(true).build());
    }

    private RecurringItem bill(String name, ItemKind kind, Account account, String amount, Integer day) {
        return recurringItemRepository.save(RecurringItem.builder().name(name).kind(kind).account(account)
                .defaultAmount(amount == null ? null : new BigDecimal(amount)).billingDay(day)
                .inExpenditure(kind.inExpenditure(null, null)).sortOrder(order++).build());
    }

    private void balance(String month, Account account, String amount) {
        monthBalanceRepository.save(MonthBalance.builder()
                .planMonth(planMonthRepository.findByMonth(LocalDate.parse(month + "-01")).orElseThrow())
                .account(account).startingBalance(new BigDecimal(amount)).build());
    }

    /** One account's field in the month's account panel, found by id: the panel lists every payment account. */
    private static String acct(Account a, String field) {
        return "$.accounts[?(@.accountId == '" + a.getId() + "')]." + field;
    }

    @Test
    void octoberReproducesTheSheet() throws Exception {
        mockMvc.perform(get("/api/months/2026-10")).andExpect(status().isOk());
        balance("2026-10", chase, "2915.91");
        balance("2026-10", dcu, "4471.51");

        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-10"))
                .andExpect(jsonPath("$.items", hasSize(12)))
                .andExpect(jsonPath("$.total").value(3633.28))
                .andExpect(jsonPath("$.expenditure").value(3633.28))
                .andExpect(jsonPath("$.unpaidCount").value(6))
                .andExpect(jsonPath(acct(chase, "accountName"), contains(chase.getName())))
                .andExpect(jsonPath(acct(chase, "expenses"), contains(2425.26)))
                .andExpect(jsonPath(acct(chase, "income"), contains(3971.44)))
                .andExpect(jsonPath(acct(chase, "remaining"), contains(4462.09)))
                .andExpect(jsonPath(acct(dcu, "expenses"), contains(1208.02)))
                .andExpect(jsonPath(acct(dcu, "remaining"), contains(7234.93)));
    }

    @Test
    void itemsSortByBillingDayWithBlankDaysLast() throws Exception {
        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath("$.items[0].name").value("Rent"))
                .andExpect(jsonPath("$.items[1].name").value("Sapphire Card"))
                .andExpect(jsonPath("$.items[2].name").value("Car"))
                .andExpect(jsonPath("$.items[5].name").value("Amex Card"))
                .andExpect(jsonPath("$.items[6].name").value("India"));
    }

    @Test
    void savingsCountInTotalButNotExpenditure() throws Exception {
        bill("Marcus", ItemKind.SAVINGS, chase, "500", 3);
        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath("$.total").value(4133.28))
                .andExpect(jsonPath("$.expenditure").value(3633.28))
                .andExpect(jsonPath(acct(chase, "expenses"), contains(2925.26)));
    }

    @Test
    void retiredItemsAreNotCopied() throws Exception {
        RecurringItem car = recurringItemRepository.findAll().stream()
                .filter(r -> r.getName().equals("Car")).findFirst().orElseThrow();
        car.setActive(false);
        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath("$.items", hasSize(11)))
                .andExpect(jsonPath("$.expenditure").value(3253.47));
    }

    private void paycheck(ItemFrequency frequency, Integer day, Integer secondDay, LocalDate anchor) {
        recurringItemRepository.save(RecurringItem.builder().name("Paycheck").kind(ItemKind.INCOME).account(chase)
                .defaultAmount(new BigDecimal("1000")).frequency(frequency).billingDay(day).secondDay(secondDay)
                .anchorDate(anchor).sortOrder(order++).build());
    }

    private static final String PAYDAYS = "$.items[?(@.name == 'Paycheck')].billingDay";

    @Test
    void biweeklyPaycheckLandsOnEveryPaydayOfTheMonth() throws Exception {
        paycheck(ItemFrequency.BIWEEKLY, null, null, LocalDate.of(2026, 9, 18));

        // Every other Friday from Sep 18: three in October, two in November.
        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath(PAYDAYS, contains(2, 16, 30)))
                .andExpect(jsonPath(acct(chase, "income"), contains(6971.44)));
        mockMvc.perform(get("/api/months/2026-11")).andExpect(jsonPath(PAYDAYS, contains(13, 27)));
    }

    @Test
    void weeklyPaycheckCountsFromAFutureAnchorToo() throws Exception {
        paycheck(ItemFrequency.WEEKLY, null, null, LocalDate.of(2026, 12, 4));

        mockMvc.perform(get("/api/months/2026-10")).andExpect(jsonPath(PAYDAYS, contains(2, 9, 16, 23, 30)));
    }

    @Test
    void twiceMonthlyPaycheckLandsOnBothDays() throws Exception {
        paycheck(ItemFrequency.TWICE_MONTHLY, 15, 31, null);

        mockMvc.perform(get("/api/months/2027-02")).andExpect(jsonPath(PAYDAYS, contains(15, 31)));
    }

    @Test
    void anEmptyMonthIsFilledOnceThereAreBills() throws Exception {
        var all = recurringItemRepository.findAll();
        all.forEach(r -> r.setActive(false));
        recurringItemRepository.saveAll(all);
        mockMvc.perform(get("/api/months/2026-12")).andExpect(jsonPath("$.items", hasSize(0)));

        all.forEach(r -> r.setActive(true));
        recurringItemRepository.saveAll(all);
        mockMvc.perform(get("/api/months/2026-12")).andExpect(jsonPath("$.items", hasSize(12)));
    }

    @Test
    void aPaycheckAddedLaterJoinsOpenMonthsFromNowOnButNotPastOnes() throws Exception {
        mockMvc.perform(get("/api/months/2099-01")).andExpect(jsonPath("$.items", hasSize(12)));
        mockMvc.perform(get("/api/months/2020-01")).andExpect(jsonPath("$.items", hasSize(12)));

        var pay = item("Paycheck", ItemKind.INCOME, chase, "1985.72", 15);
        pay.remove("amount");
        pay.put("defaultAmount", "1985.72");
        pay.put("frequency", "TWICE_MONTHLY");
        pay.put("secondDay", 30);
        mockMvc.perform(post("/api/recurring-items").contentType("application/json").content(json(pay)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/months/2099-01"))
                .andExpect(jsonPath(PAYDAYS, contains(15, 30)))
                .andExpect(jsonPath("$.items", hasSize(14)));
        mockMvc.perform(get("/api/months/2020-01")).andExpect(jsonPath("$.items", hasSize(12)));
    }

    @Test
    void listReturnsExpenditureOldestFirst() throws Exception {
        mockMvc.perform(get("/api/months/2026-10"));
        mockMvc.perform(get("/api/months/2026-09"));
        mockMvc.perform(get("/api/months"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].month").value("2026-09"))
                .andExpect(jsonPath("$[1].expenditure").value(3633.28));
    }

    @Test
    void invalidMonthReturns400() throws Exception {
        mockMvc.perform(get("/api/months/2026-13"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'month'"));
    }

    private String itemId(String name) throws Exception {
        return itemId("2026-10", name);
    }

    private String itemId(String month, String name) throws Exception {
        String json = mockMvc.perform(get("/api/months/" + month)).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json).get("items").valueStream()
                .filter(i -> i.get("name").asString().equals(name)).findFirst().orElseThrow().get("id").asString();
    }

    private Map<String, Object> item(String name, ItemKind kind, Account account, String amount, Integer day) {
        var map = new HashMap<String, Object>();
        map.put("name", name);
        map.put("kind", kind.name());
        map.put("accountId", account.getId().toString());
        map.put("amount", amount);
        map.put("billingDay", day);
        return map;
    }

    private String json(Object o) {
        return objectMapper.writeValueAsString(o);
    }

    @Test
    void setBalanceThroughApiDrivesRemaining() throws Exception {
        mockMvc.perform(put("/api/months/2026-10/balances/" + chase.getId()).contentType("application/json")
                        .content("{\"startingBalance\": 2915.91}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(acct(chase, "startingBalance"), contains(2915.91)))
                .andExpect(jsonPath(acct(chase, "remaining"), contains(4462.09)));
        mockMvc.perform(put("/api/months/2026-10/balances/" + chase.getId()).contentType("application/json")
                        .content("{\"startingBalance\": 3000}"))
                .andExpect(jsonPath(acct(chase, "remaining"), contains(4546.18)));
    }

    @Test
    void balanceForUnknownAccountReturns404() throws Exception {
        mockMvc.perform(put("/api/months/2026-10/balances/" + UUID.randomUUID()).contentType("application/json")
                        .content("{\"startingBalance\": 1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Account not found"));
    }

    @Test
    void eachBillChoosesWhetherItCountsTowardExpenditure() throws Exception {
        var amex = item("Amex Card", ItemKind.CARD_PAYMENT, dcu, "433.14", 27);
        amex.put("inExpenditure", false);
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json").content(json(amex)))
                .andExpect(jsonPath("$.total").value(3633.28))
                .andExpect(jsonPath("$.expenditure").value(3200.14));

        // Left out, the choice is kept rather than reset to the kind's default.
        amex.remove("inExpenditure");
        amex.put("status", "PAID");
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json").content(json(amex)))
                .andExpect(jsonPath("$.expenditure").value(3200.14));

        var marcus = item("Marcus", ItemKind.SAVINGS, chase, "500", 3);
        marcus.put("inExpenditure", true);
        mockMvc.perform(post("/api/months/2026-10/items").contentType("application/json").content(json(marcus)))
                .andExpect(jsonPath("$.expenditure").value(3700.14));
    }

    @Test
    void editingAMonthChangesOnlyThatMonth() throws Exception {
        var body = item("Amex Card", ItemKind.CARD_PAYMENT, dcu, "500.00", 27);
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json").content(json(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expenditure").value(3700.14));
        mockMvc.perform(get("/api/months/2026-11"))
                .andExpect(jsonPath("$.expenditure").value(3633.28));
    }

    @Test
    void markingPaidSetsTodayAndPendingClearsIt() throws Exception {
        String rent = itemId("Rent");
        var body = item("Rent", ItemKind.EXPENSE, chase, "2010.82", 1);
        body.put("status", "PAID");
        mockMvc.perform(put("/api/months/2026-10/items/" + rent).contentType("application/json").content(json(body)))
                .andExpect(jsonPath(RENT + ".status", contains("PAID")))
                .andExpect(jsonPath(RENT + ".paidOn", contains(LocalDate.now().toString())))
                .andExpect(jsonPath("$.unpaidCount").value(5));
        body.put("status", "PENDING");
        mockMvc.perform(put("/api/months/2026-10/items/" + rent).contentType("application/json").content(json(body)))
                .andExpect(jsonPath(RENT + ".paidOn", contains((Object) null)))
                .andExpect(jsonPath("$.unpaidCount").value(6));
    }

    @Test
    void anEditedBillKeepsItsPlaceAndPaidBillsSinkToTheBottom() throws Exception {
        // One-off rows share a sort order, like bills set up in the wizard, so only the tie-break orders them.
        for (String name : new String[] {"Gift", "Book", "Dinner"}) {
            mockMvc.perform(post("/api/months/2026-10/items").contentType("application/json").content(json(item(name, ItemKind.EXPENSE, dcu, "10.00", 12))));
        }
        String day12 = "$.items[?(@.billingDay == 12)].name";
        var book = item("Book", ItemKind.EXPENSE, dcu, "25.00", 12);
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Book")).contentType("application/json").content(json(book)))
                .andExpect(jsonPath(day12, contains("Book", "Dinner", "Gift")));

        book.put("status", "PAID");
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Book")).contentType("application/json").content(json(book)))
                .andExpect(jsonPath(day12, contains("Dinner", "Gift", "Book")))
                .andExpect(jsonPath("$.items[-1:].name", contains("Book")));
    }

    @Test
    void aScheduledBillIsMarkedPaidOnItsScheduledDay() throws Exception {
        String amex = "$.items[?(@.name == 'Amex Card')]";
        var later = item("Amex Card", ItemKind.CARD_PAYMENT, dcu, "433.14", 27);
        later.put("scheduledOn", LocalDate.now().plusDays(1).toString());
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json").content(json(later)))
                .andExpect(jsonPath(amex + ".scheduledOn", contains(LocalDate.now().plusDays(1).toString())))
                .andExpect(jsonPath(amex + ".status", contains("PENDING")));

        // Its day has come: paid, on the day it went out.
        var past = item("Amex Card", ItemKind.CARD_PAYMENT, dcu, "433.14", 27);
        past.put("scheduledOn", "2026-10-20");
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json").content(json(past)))
                .andExpect(jsonPath(amex + ".status", contains("PAID")))
                .andExpect(jsonPath(amex + ".paidOn", contains("2026-10-20")));

        // Unticked with the date cleared, it stays unpaid; next month starts unscheduled.
        mockMvc.perform(put("/api/months/2026-10/items/" + itemId("Amex Card")).contentType("application/json")
                        .content(json(item("Amex Card", ItemKind.CARD_PAYMENT, dcu, "433.14", 27))))
                .andExpect(jsonPath(amex + ".status", contains("PENDING")))
                .andExpect(jsonPath(amex + ".scheduledOn", contains((Object) null)));
        mockMvc.perform(get("/api/months/2026-11")).andExpect(jsonPath(amex + ".scheduledOn", contains((Object) null)));
    }

    @Test
    void oneOffItemCanBeAddedAndDeleted() throws Exception {
        mockMvc.perform(post("/api/months/2026-10/items").contentType("application/json")
                        .content(json(item("Car repair", ItemKind.EXPENSE, dcu, "120.00", 12))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items", hasSize(13)))
                .andExpect(jsonPath("$.items[3].name").value("Car repair"))
                .andExpect(jsonPath("$.items[3].recurringItemId").doesNotExist())
                .andExpect(jsonPath("$.expenditure").value(3753.28));
        mockMvc.perform(delete("/api/months/2026-10/items/" + itemId("Car repair")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(12)))
                .andExpect(jsonPath("$.expenditure").value(3633.28));
    }

    @Test
    void invalidItemReturns400() throws Exception {
        mockMvc.perform(post("/api/months/2026-10/items").contentType("application/json")
                        .content(json(item("", ItemKind.EXPENSE, dcu, "0", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.amount").exists())
                .andExpect(jsonPath("$.errors.billingDay").exists());
    }

    @Test
    void itemFromAnotherMonthReturns404() throws Exception {
        String rent = itemId("Rent");
        mockMvc.perform(delete("/api/months/2026-11/items/" + rent))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Bill not found"));
    }

    @Test
    void aPaymentAccountWithNothingThisMonthStillGetsARowToTypeItsBalance() throws Exception {
        Account savings = account("Spare");
        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath(acct(savings, "startingBalance"), contains((Object) null)))
                .andExpect(jsonPath(acct(savings, "remaining"), contains(0)));
    }

    @Test
    void eachBillCarriesLastMonthsAmountAsItsEstimate() throws Exception {
        mockMvc.perform(get("/api/months/2026-09")).andExpect(jsonPath(RENT + ".lastAmount", contains((Object) null)));
        var rent = item("Rent", ItemKind.EXPENSE, chase, "2100.00", 1);
        mockMvc.perform(put("/api/months/2026-09/items/" + itemId("2026-09", "Rent")).contentType("application/json").content(json(rent)));

        mockMvc.perform(get("/api/months/2026-10"))
                .andExpect(jsonPath(RENT + ".amount", contains(2010.82)))
                .andExpect(jsonPath(RENT + ".lastAmount", contains(2100.0)))
                .andExpect(jsonPath("$.items[?(@.name == 'India')].lastAmount", contains((Object) null)));
    }
}

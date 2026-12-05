package com.expence.expenceApi.service;

import com.expence.expenceApi.dao.MonthBalanceRepository;
import com.expence.expenceApi.dao.MonthItemRepository;
import com.expence.expenceApi.dao.PlanMonthRepository;
import com.expence.expenceApi.dao.RecurringItemRepository;
import com.expence.expenceApi.exception.NotFoundException;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.ItemKind;
import com.expence.expenceApi.model.finance.ItemStatus;
import com.expence.expenceApi.model.finance.MonthBalance;
import com.expence.expenceApi.model.finance.MonthItem;
import com.expence.expenceApi.model.finance.PlanMonth;
import com.expence.expenceApi.model.finance.RecurringItem;
import com.expence.expenceApi.model.finance.rest.MonthBalanceRequest;
import com.expence.expenceApi.model.finance.rest.MonthDTO;
import com.expence.expenceApi.model.finance.rest.MonthItemRequest;
import com.expence.expenceApi.model.finance.rest.MonthSummaryDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class MonthService {

    private static final Set<ItemKind> OUTGOING = Set.of(ItemKind.EXPENSE, ItemKind.CARD_PAYMENT, ItemKind.SAVINGS);

    /**
     * Unpaid first, paid at the bottom, each by billing day. Name and id break ties so an edited row
     * keeps its place: left to the database, ties come back in storage order, and Postgres stores an
     * updated row as a new version at the end.
     */
    private static final Comparator<MonthItem> SHEET_ORDER = Comparator
            .comparing((MonthItem i) -> i.getStatus() == ItemStatus.PAID)
            .thenComparing(MonthItem::getBillingDay, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(MonthItem::getSortOrder)
            .thenComparing(MonthItem::getName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(MonthItem::getId);

    private final PlanMonthRepository planMonthRepository;
    private final MonthItemRepository monthItemRepository;
    private final MonthBalanceRepository monthBalanceRepository;
    private final RecurringItemRepository recurringItemRepository;
    private final AccountService accountService;

    /** Opening a month that doesn't exist yet, or has no rows, starts it from the active recurring items. */
    @Transactional
    public MonthDTO get(YearMonth month) {
        return view(plan(month));
    }

    /** A month as it stands, without creating it: for readers like reminders that must not open months. */
    @Transactional
    public Optional<MonthDTO> find(YearMonth month) {
        return planMonthRepository.findByMonth(month.atDay(1)).map(this::view);
    }

    /** Adds a one-off row: not tied to a recurring item, so it never repeats. */
    @Transactional
    public MonthDTO addItem(YearMonth month, MonthItemRequest request) {
        PlanMonth plan = plan(month);
        MonthItem item = MonthItem.builder().planMonth(plan).build();
        apply(item, request);
        monthItemRepository.save(item);
        return view(plan);
    }

    @Transactional
    public MonthDTO updateItem(YearMonth month, UUID id, MonthItemRequest request) {
        MonthItem item = requireItem(month, id);
        apply(item, request);
        return view(item.getPlanMonth());
    }

    @Transactional
    public MonthDTO deleteItem(YearMonth month, UUID id) {
        MonthItem item = requireItem(month, id);
        monthItemRepository.delete(item);
        monthItemRepository.flush();
        return view(item.getPlanMonth());
    }

    @Transactional
    public MonthDTO setBalance(YearMonth month, UUID accountId, MonthBalanceRequest request) {
        PlanMonth plan = plan(month);
        MonthBalance balance = monthBalanceRepository.findByPlanMonthIdAndAccountId(plan.getId(), accountId)
                .orElseGet(() -> MonthBalance.builder().planMonth(plan).account(accountService.require(accountId)).build());
        balance.setStartingBalance(request.getStartingBalance());
        monthBalanceRepository.save(balance);
        return view(plan);
    }

    /**
     * An empty month (opened before any bills were set up, or emptied by hand) is filled again,
     * since there is nothing in it to lose.
     */
    private PlanMonth plan(YearMonth month) {
        PlanMonth plan = planMonthRepository.findByMonth(month.atDay(1))
                .orElseGet(() -> planMonthRepository.save(PlanMonth.builder().month(month.atDay(1)).build()));
        if (!monthItemRepository.existsByPlanMonthId(plan.getId())) copyRecurring(plan);
        return plan;
    }

    private MonthItem requireItem(YearMonth month, UUID id) {
        return monthItemRepository.findById(id)
                .filter(i -> i.getPlanMonth().getMonth().equals(month.atDay(1)))
                .orElseThrow(() -> new NotFoundException("Bill not found"));
    }

    /** The DB rejects a paid date on a pending row, so status drives it. */
    private void apply(MonthItem item, MonthItemRequest request) {
        boolean paid = request.getStatus() == ItemStatus.PAID;
        item.setName(request.getName().trim());
        item.setKind(request.getKind());
        item.setAccount(accountService.requirePayment(request.getAccountId(), item.getAccount()));
        // A one-off card payment may have no card; a row copied from a card bill keeps the bill's.
        Account card = request.getCardAccountId() == null ? item.getCardAccount() : accountService.requireCard(request.getCardAccountId(), null, null);
        item.setCardAccount(item.getKind() == ItemKind.CARD_PAYMENT ? card : null);
        item.setAmount(request.getAmount());
        item.setBillingDay(request.getBillingDay());
        item.setInExpenditure(item.getKind().inExpenditure(request.getInExpenditure(), item.getId() == null ? null : item.isInExpenditure()));
        item.setScheduledOn(request.getScheduledOn());
        item.setStatus(paid ? ItemStatus.PAID : ItemStatus.PENDING);
        item.setPaidOn(!paid ? null : request.getPaidOn() != null ? request.getPaidOn() : LocalDate.now());
    }

    /** Every read settles scheduled payments first, so a bill whose day has come shows as paid. */
    private MonthDTO view(PlanMonth plan) {
        monthItemRepository.payScheduled(LocalDate.now(), ItemStatus.PENDING, ItemStatus.PAID);
        YearMonth month = YearMonth.from(plan.getMonth());
        List<MonthItem> items = monthItemRepository.findAllByPlanMonthId(plan.getId());
        List<MonthBalance> balances = monthBalanceRepository.findAllByPlanMonthId(plan.getId());
        Map<String, BigDecimal> last = lastAmounts(month.minusMonths(1));
        return MonthDTO.builder()
                .month(month)
                .items(items.stream().sorted(SHEET_ORDER).map(i -> toDto(i, last)).toList())
                .accounts(accountTotals(items, balances, accountService.paymentAccounts()))
                .total(sum(items, i -> OUTGOING.contains(i.getKind())))
                .expenditure(sum(items, MonthItem::isInExpenditure))
                .unpaidCount((int) items.stream().filter(MonthService::isDue).count())
                .unpaidTotal(sum(items, MonthService::isDue))
                .build();
    }

    // ponytail: one items query per month; fine for a few dozen months. Aggregate in SQL if the list grows slow.
    @Transactional(readOnly = true)
    public List<MonthSummaryDTO> list() {
        return planMonthRepository.findAllByOrderByMonthAsc().stream().map(plan -> {
            List<MonthItem> items = monthItemRepository.findAllByPlanMonthId(plan.getId());
            return MonthSummaryDTO.builder()
                    .month(YearMonth.from(plan.getMonth()))
                    .total(sum(items, i -> OUTGOING.contains(i.getKind())))
                    .expenditure(sum(items, MonthItem::isInExpenditure))
                    .build();
        }).toList();
    }

    /**
     * A bill or paycheck added after a month was opened joins it too, from this month on,
     * so setting up pay mid-month shows in the current plan. Past months stay as they were.
     */
    @Transactional
    public void addToOpenMonths(RecurringItem item) {
        if (!item.isActive()) return;
        planMonthRepository.findAllByMonthGreaterThanEqual(YearMonth.now().atDay(1))
                .forEach(plan -> copy(plan, List.of(item)));
    }

    private void copyRecurring(PlanMonth plan) {
        copy(plan, recurringItemRepository.findAllByOrderBySortOrderAscNameAsc().stream().filter(RecurringItem::isActive).toList());
    }

    private void copy(PlanMonth plan, List<RecurringItem> items) {
        YearMonth month = YearMonth.from(plan.getMonth());
        monthItemRepository.saveAll(items.stream()
                .flatMap(r -> r.daysIn(month).stream().map(day -> MonthItem.builder()
                        .planMonth(plan)
                        .recurringItem(r)
                        .name(r.getName())
                        .kind(r.getKind())
                        .account(r.getAccount())
                        .cardAccount(r.getCardAccount())
                        .amount(r.getDefaultAmount())
                        .billingDay(day)
                        .inExpenditure(r.isInExpenditure())
                        .sortOrder(r.getSortOrder())
                        .build()))
                .toList());
    }

    /**
     * Last month's amount per recurring bill and day, read without opening that month. A bill that
     * lands twice a month matches by day; one whose day moved falls back to its first row.
     */
    private Map<String, BigDecimal> lastAmounts(YearMonth month) {
        Map<String, BigDecimal> last = new HashMap<>();
        planMonthRepository.findByMonth(month.atDay(1)).ifPresent(plan -> monthItemRepository.findAllByPlanMonthId(plan.getId()).stream()
                .filter(i -> i.getRecurringItem() != null && i.getAmount() != null)
                .forEach(i -> {
                    last.putIfAbsent(i.getRecurringItem().getId().toString(), i.getAmount());
                    last.put(i.getRecurringItem().getId() + ":" + i.getBillingDay(), i.getAmount());
                }));
        return last;
    }

    /** One row per payment account, plus any other account with a balance or an item this month, sorted by name. */
    private static List<MonthDTO.AccountTotals> accountTotals(List<MonthItem> items, List<MonthBalance> balances, List<Account> payment) {
        Map<String, Account> accounts = new TreeMap<>();
        Stream.of(payment.stream(), items.stream().map(MonthItem::getAccount), balances.stream().map(MonthBalance::getAccount))
                .flatMap(s -> s)
                .forEach(a -> accounts.put(a.getName(), a));
        return accounts.values().stream().map(account -> {
            BigDecimal start = balances.stream()
                    .filter(b -> b.getAccount().getId().equals(account.getId()))
                    .map(MonthBalance::getStartingBalance)
                    .findFirst().orElse(null);
            List<MonthItem> own = items.stream().filter(i -> i.getAccount().getId().equals(account.getId())).toList();
            BigDecimal income = sum(own, i -> i.getKind() == ItemKind.INCOME);
            BigDecimal expenses = sum(own, i -> OUTGOING.contains(i.getKind()));
            return MonthDTO.AccountTotals.builder()
                    .accountId(account.getId())
                    .accountName(account.getName())
                    .startingBalance(start)
                    .income(income)
                    .expenses(expenses)
                    .remaining((start == null ? BigDecimal.ZERO : start).add(income).subtract(expenses))
                    .build();
        }).toList();
    }

    private static boolean isDue(MonthItem item) {
        return OUTGOING.contains(item.getKind()) && item.getAmount() != null && item.getStatus() == ItemStatus.PENDING;
    }

    /** Blank amounts count as zero. */
    private static BigDecimal sum(Collection<MonthItem> items, Predicate<MonthItem> filter) {
        return items.stream().filter(filter)
                .map(i -> i.getAmount() == null ? BigDecimal.ZERO : i.getAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static MonthDTO.Item toDto(MonthItem item, Map<String, BigDecimal> last) {
        String recurring = item.getRecurringItem() == null ? null : item.getRecurringItem().getId().toString();
        return MonthDTO.Item.builder()
                .id(item.getId())
                .recurringItemId(item.getRecurringItem() == null ? null : item.getRecurringItem().getId())
                .name(item.getName())
                .kind(item.getKind())
                .accountId(item.getAccount().getId())
                .accountName(item.getAccount().getName())
                .cardAccountId(item.getCardAccount() == null ? null : item.getCardAccount().getId())
                .cardAccountName(item.getCardAccount() == null ? null : item.getCardAccount().getName())
                .amount(item.getAmount())
                .lastAmount(recurring == null ? null : last.getOrDefault(recurring + ":" + item.getBillingDay(), last.get(recurring)))
                .billingDay(item.getBillingDay())
                .inExpenditure(item.isInExpenditure())
                .scheduledOn(item.getScheduledOn())
                .sortOrder(item.getSortOrder())
                .status(item.getStatus())
                .paidOn(item.getPaidOn())
                .build();
    }
}

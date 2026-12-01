package com.expence.expenceApi.service;

import com.expence.expenceApi.dao.SubscriptionRepository;
import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.exception.ConflictException;
import com.expence.expenceApi.exception.NotFoundException;
import com.expence.expenceApi.model.finance.Subscription;
import com.expence.expenceApi.model.finance.SubscriptionCycle;
import com.expence.expenceApi.model.finance.Transaction;
import com.expence.expenceApi.model.finance.TransactionType;
import com.expence.expenceApi.model.finance.rest.SubscriptionDTO;
import com.expence.expenceApi.model.finance.rest.SubscriptionRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Subscriptions, tied to imported purchases by merchant words: those give each one its last charge, and
 * merchants that charge on a regular cycle become suggestions.
 */
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    /** How far back charges are read: a little over a year, so a yearly renewal shows twice. */
    private static final int HISTORY_DAYS = 400;
    /** A suggestion's charges may differ by this share of their middle amount (a price change, tax). */
    private static final BigDecimal AMOUNT_SPREAD = new BigDecimal("0.2");

    private final SubscriptionRepository subscriptionRepository;
    private final TransactionRepository transactionRepository;
    private final AccountService accountService;
    private final CategoryService categoryService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<SubscriptionDTO> list() {
        LocalDate today = LocalDate.now(clock);
        List<Transaction> purchases = purchases(today);
        return subscriptionRepository.findAll().stream()
                .map(s -> toDto(s, charges(purchases, s.getMatchPattern()), today))
                .sorted(Comparator.comparing(SubscriptionDTO::active).reversed()
                        .thenComparing(SubscriptionDTO::monthlyCost, Comparator.reverseOrder()))
                .toList();
    }

    @Transactional
    public SubscriptionDTO create(SubscriptionRequest request) {
        if (subscriptionRepository.existsByNameIgnoreCase(request.name().trim())) throw duplicate(request.name());
        Subscription s = new Subscription();
        apply(s, request);
        return view(subscriptionRepository.save(s));
    }

    @Transactional
    public SubscriptionDTO update(UUID id, SubscriptionRequest request) {
        Subscription s = require(id);
        if (subscriptionRepository.existsByNameIgnoreCaseAndIdNot(request.name().trim(), id)) throw duplicate(request.name());
        apply(s, request);
        return view(s);
    }

    @Transactional
    public void delete(UUID id) {
        subscriptionRepository.delete(require(id));
    }

    /**
     * Merchants charging about the same amount on a weekly, monthly, quarterly or yearly rhythm, that no tracked
     * subscription matches and that weren't dismissed. Biggest monthly cost first.
     */
    @Transactional(readOnly = true)
    public List<SubscriptionDTO.Suggestion> suggestions() {
        LocalDate today = LocalDate.now(clock);
        List<Transaction> purchases = purchases(today);
        List<String> tracked = subscriptionRepository.findAll().stream().map(Subscription::getMatchPattern).filter(p -> p != null).toList();
        Set<String> dismissed = subscriptionRepository.dismissedKeys();
        Map<String, List<Transaction>> byMerchant = purchases.stream()
                .collect(Collectors.groupingBy(t -> CategoryRuleService.key(description(t))));
        return byMerchant.entrySet().stream()
                .filter(e -> !e.getKey().isEmpty() && !dismissed.contains(e.getKey()))
                .filter(e -> tracked.stream().noneMatch(p -> matches(description(e.getValue().getFirst()), p)))
                .map(e -> suggestion(e.getKey(), e.getValue()))
                .filter(s -> s != null)
                .sorted(Comparator.comparing(SubscriptionDTO.Suggestion::monthlyCost).reversed())
                .toList();
    }

    @Transactional
    public void dismiss(String key) {
        subscriptionRepository.dismiss(CategoryRuleService.words(key));
    }

    /**
     * A subscription charges once per cycle: enough charges (3, or 2 for the long cycles), gaps that agree on
     * a cycle, and amounts within {@link #AMOUNT_SPREAD} of each other. Groceries fail the gaps; a shop visited
     * monthly fails the amounts.
     */
    private static SubscriptionDTO.Suggestion suggestion(String key, List<Transaction> charges) {
        List<Transaction> sorted = charges.stream().sorted(Comparator.comparing(Transaction::getOccurredOn)).toList();
        if (sorted.size() < 2) return null;
        List<Long> gaps = IntStream.range(1, sorted.size())
                .mapToObj(i -> ChronoUnit.DAYS.between(sorted.get(i - 1).getOccurredOn(), sorted.get(i).getOccurredOn())).sorted().toList();
        SubscriptionCycle cycle = SubscriptionCycle.fromGap(gaps.get(gaps.size() / 2));
        if (cycle == null || gaps.stream().anyMatch(g -> SubscriptionCycle.fromGap(g) != cycle)) return null;
        if (sorted.size() < 3 && (cycle == SubscriptionCycle.WEEKLY || cycle == SubscriptionCycle.MONTHLY)) return null;
        List<BigDecimal> amounts = sorted.stream().map(t -> t.getAmount().abs()).sorted().toList();
        BigDecimal middle = amounts.get(amounts.size() / 2);
        if (amounts.stream().anyMatch(a -> a.subtract(middle).abs().compareTo(middle.multiply(AMOUNT_SPREAD)) > 0)) return null;
        Transaction last = sorted.getLast();
        BigDecimal amount = last.getAmount().abs();
        return new SubscriptionDTO.Suggestion(key, description(last), amount, cycle, cycle.monthly(amount), last.getOccurredOn(),
                sorted.size(), last.getAccount().getId(), last.getAccount().getName());
    }

    private void apply(Subscription s, SubscriptionRequest r) {
        s.setName(r.name().trim());
        s.setAmount(r.amount());
        s.setCycle(r.cycle());
        s.setNextRenewal(r.nextRenewal());
        s.setAccount(r.accountId() == null ? null : accountService.require(r.accountId()));
        s.setCategory(r.categoryId() == null ? null : categoryService.require(r.categoryId()));
        String pattern = CategoryRuleService.words(r.matchPattern() == null || r.matchPattern().isBlank() ? r.name() : r.matchPattern());
        s.setMatchPattern(pattern.isEmpty() ? null : pattern);
        boolean active = r.active() == null || r.active();
        s.setActive(active);
        s.setCancelledOn(active ? null : r.cancelledOn() != null ? r.cancelledOn() : LocalDate.now(clock));
        s.setNotes(r.notes() == null || r.notes().isBlank() ? null : r.notes().trim());
    }

    private SubscriptionDTO view(Subscription s) {
        LocalDate today = LocalDate.now(clock);
        return toDto(s, charges(purchases(today), s.getMatchPattern()), today);
    }

    private List<Transaction> purchases(LocalDate today) {
        return transactionRepository.findAllByTypeAndOccurredOnGreaterThanEqual(TransactionType.EXPENSE, today.minusDays(HISTORY_DAYS)).stream()
                .filter(t -> t.getTransferGroupId() == null && (t.getCategory() == null || !t.getCategory().isExcluded()))
                .toList();
    }

    private static List<Transaction> charges(List<Transaction> purchases, String pattern) {
        if (pattern == null) return List.of();
        return purchases.stream().filter(t -> matches(description(t), pattern))
                .sorted(Comparator.comparing(Transaction::getOccurredOn)).toList();
    }

    private static boolean matches(String description, String pattern) {
        return (" " + CategoryRuleService.words(description) + " ").contains(" " + pattern + " ");
    }

    /** A cancelled subscription has no next renewal; an active one rolls its known date (or last charge) forward. */
    private static SubscriptionDTO toDto(Subscription s, List<Transaction> charges, LocalDate today) {
        Transaction last = charges.isEmpty() ? null : charges.getLast();
        LocalDate known = s.getNextRenewal() != null ? s.getNextRenewal() : last == null ? null : s.getCycle().after(last.getOccurredOn());
        return new SubscriptionDTO(s.getId(), s.getName(), s.getAmount(), s.getCycle(),
                s.getCycle().monthly(s.getAmount()).setScale(2, RoundingMode.HALF_UP),
                s.isActive() && known != null ? s.getCycle().onOrAfter(known, today) : null,
                s.getAccount() == null ? null : s.getAccount().getId(), s.getAccount() == null ? null : s.getAccount().getName(),
                s.getCategory() == null ? null : s.getCategory().getId(), s.getCategory() == null ? null : s.getCategory().getName(),
                s.getMatchPattern(), s.isActive(), s.getCancelledOn(), s.getNotes(),
                last == null ? null : last.getOccurredOn(), last == null ? null : last.getAmount().abs(), charges.size());
    }

    private Subscription require(UUID id) {
        return subscriptionRepository.findById(id).orElseThrow(() -> new NotFoundException("Subscription not found"));
    }

    private static String description(Transaction t) {
        return t.getDescription() == null ? "" : t.getDescription();
    }

    private static ConflictException duplicate(String name) {
        return new ConflictException("A subscription named '" + name.trim() + "' already exists");
    }
}

package com.expence.expenceApi.service;

import com.expence.expenceApi.dao.CategoryRepository;
import com.expence.expenceApi.dao.CategoryRuleRepository;
import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.exception.NotFoundException;
import com.expence.expenceApi.model.finance.AccountType;
import com.expence.expenceApi.model.finance.Category;
import com.expence.expenceApi.model.finance.CategoryKind;
import com.expence.expenceApi.model.finance.CategoryRule;
import com.expence.expenceApi.model.finance.Transaction;
import com.expence.expenceApi.model.finance.TransactionType;
import com.expence.expenceApi.model.finance.rest.CategoryRuleDTO;
import com.expence.expenceApi.model.finance.rest.CategoryRuleRequest;
import com.expence.expenceApi.model.finance.rest.MerchantDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Categorises by merchant. Descriptions are compared as {@link #words}, so "TRADER JOE'S #123 BOSTON"
 * and "Trader Joe's 456" are the same merchant, and a rule files every transaction containing its pattern.
 */
@Service
@RequiredArgsConstructor
public class CategoryRuleService {

    /** A merchant is grouped by its first few words; the rest is usually a store number or town. */
    private static final int KEY_WORDS = 3;

    private final CategoryRuleRepository ruleRepository;
    private final TransactionRepository transactionRepository;
    private final CategoryService categoryService;
    private final CategoryRepository categoryRepository;

    /**
     * Words card issuers use in their category column (Chase, Discover, Capital One, Amex), checked in order;
     * the first hit names a default category. Travel comes before Transport so "car rental" is travel, and
     * Utilities before Transport so "gas & electric" is a utility.
     */
    private static final List<Map.Entry<String, List<String>>> BANK_CATEGORIES = List.of(
            Map.entry("Groceries", List.of("grocer", "supermarket")),
            Map.entry("Dining", List.of("restaurant", "food & drink", "dining", "fast food", "coffee")),
            Map.entry("Travel", List.of("travel", "airfare", "airline", "lodging", "hotel", "car rental")),
            Map.entry("Rent", List.of("rent", "mortgage")),
            Map.entry("Utilities", List.of("utilit", "phone", "cable", "internet", "bills")),
            Map.entry("Transport", List.of("gas", "fuel", "automotive", "transport", "parking", "toll")),
            Map.entry("Health", List.of("health", "medical", "pharmac", "drug store")),
            Map.entry("Entertainment", List.of("entertainment", "movie", "music", "streaming", "recreation")),
            Map.entry("Shopping", List.of("merchandise", "shopping", "department store", "clothing", "home")));

    /**
     * Lower case, single letters dropped, and no numbers: store numbers, dates and reference codes vary per purchase.
     * Digits at a word's ends are trimmed ("FORDCREDIT261207" is fordcredit); a word with digits inside is a code
     * ("RMTLY* AE8A6") and goes, so every transfer from one merchant groups together.
     */
    static String words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .map(w -> w.replaceAll("^\\d+|\\d+$", ""))
                .filter(w -> w.length() > 1 && w.chars().noneMatch(Character::isDigit))
                .collect(Collectors.joining(" "));
    }

    static String key(String description) {
        return Arrays.stream(words(description).split(" ")).limit(KEY_WORDS).collect(Collectors.joining(" "));
    }

    @Transactional(readOnly = true)
    public List<CategoryRuleDTO> list() {
        return ruleRepository.findAll().stream()
                .sorted(Comparator.comparing(CategoryRule::getPattern))
                .map(CategoryRuleService::toDto).toList();
    }

    /** Saving a pattern that exists moves it to the new category. Either way it files what's uncategorised now. */
    @Transactional
    public CategoryRuleDTO.Saved save(CategoryRuleRequest request) {
        String pattern = words(request.pattern());
        if (pattern.isEmpty()) throw new IllegalArgumentException("A rule needs a merchant name with letters in it");
        Category category = categoryService.require(request.categoryId());
        CategoryRule rule = ruleRepository.findByPattern(pattern)
                .orElseGet(() -> CategoryRule.builder().pattern(pattern).build());
        rule.setCategory(category);
        ruleRepository.save(rule);
        int applied = categorize(transactionRepository.findAllByCategoryIsNullAndTransferGroupIdIsNull(), List.of(rule));
        return new CategoryRuleDTO.Saved(toDto(rule), applied);
    }

    /** Transactions it already filed keep their category. */
    @Transactional
    public void delete(UUID id) {
        ruleRepository.delete(ruleRepository.findById(id).orElseThrow(() -> new NotFoundException("Rule not found")));
    }

    /** Uncategorised transactions grouped by merchant and direction, biggest total first. */
    @Transactional(readOnly = true)
    public List<MerchantDTO> merchants() {
        Map<String, List<Transaction>> groups = transactionRepository.findAllByCategoryIsNullAndTransferGroupIdIsNull().stream()
                .collect(Collectors.groupingBy(t -> key(description(t)) + "|" + t.getType(), LinkedHashMap::new, Collectors.toList()));
        return groups.values().stream().map(g -> new MerchantDTO(key(description(g.getFirst())), description(g.getFirst()),
                        g.getFirst().getType(), g.stream().allMatch(CategoryRuleService::isRefund),
                        g.size(), g.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add).abs()))
                .sorted(Comparator.comparing(MerchantDTO::total).reversed())
                .toList();
    }

    /** Re-runs every saved rule over what is still uncategorised, e.g. after starter rules arrive. */
    @Transactional
    public int applyAll() {
        return categorize(transactionRepository.findAllByCategoryIsNullAndTransferGroupIdIsNull(), ruleRepository.findAll());
    }

    /**
     * Files purchases no rule matched by the category their card statement gave them: your category of that
     * name if you have one, else the default category its words point to. A refund on a card takes the
     * category too; card payments were filed by their rules first, and money in on checking is left alone.
     */
    public void categorizeByBankCategory(Map<Transaction, String> bankCategories) {
        Map<String, Category> byName = categoryRepository.findAllByKindOrderByNameAsc(CategoryKind.EXPENSE).stream()
                .filter(c -> !c.isExcluded())
                .collect(Collectors.toMap(c -> c.getName().toLowerCase(Locale.ROOT), c -> c, (a, b) -> a));
        bankCategories.forEach((t, raw) -> {
            if (t.getCategory() != null || (t.getType() != TransactionType.EXPENSE && !isRefund(t)) || raw.isBlank()) return;
            String name = raw.trim().toLowerCase(Locale.ROOT);
            Category category = byName.containsKey(name) ? byName.get(name) : BANK_CATEGORIES.stream()
                    .filter(e -> e.getValue().stream().anyMatch(name::contains))
                    .findFirst().map(e -> byName.get(e.getKey().toLowerCase(Locale.ROOT))).orElse(null);
            if (category != null) t.setCategory(category);
        });
    }

    /** Files new transactions (an import) by the saved rules. */
    public void categorize(Collection<Transaction> transactions) {
        categorize(transactions, ruleRepository.findAll());
    }

    /**
     * The longest matching pattern wins, being the most specific. A rule only applies where its category
     * {@link #fits}, so "payment thank you" can file money in without touching money out.
     */
    private static int categorize(Collection<Transaction> transactions, List<CategoryRule> rules) {
        List<CategoryRule> longestFirst = rules.stream().sorted(Comparator.comparing((CategoryRule r) -> r.getPattern().length()).reversed()).toList();
        int applied = 0;
        for (Transaction t : transactions) {
            if (t.getCategory() != null || t.getTransferGroupId() != null) continue;
            String merchant = " " + words(description(t)) + " ";
            for (CategoryRule r : longestFirst) {
                if (fits(r.getCategory(), t) && merchant.contains(" " + r.getPattern() + " ")) {
                    t.setCategory(r.getCategory());
                    applied++;
                    break;
                }
            }
        }
        return applied;
    }

    /**
     * An income category holds money in; an expense category holds money out, and money in on a credit card,
     * which is a refund. Money in on a checking account is not, so an expense rule never files a paycheck
     * ("TARGET CORP PAYROLL" stays out of Shopping).
     */
    static boolean fits(Category category, Transaction t) {
        boolean in = t.getType() == TransactionType.INCOME;
        return category.getKind() == CategoryKind.INCOME ? in : !in || isRefund(t);
    }

    static boolean isRefund(Transaction t) {
        return t.getType() == TransactionType.INCOME && t.getAccount().getType() == AccountType.CREDIT_CARD;
    }

    private static String description(Transaction t) {
        return t.getDescription() == null ? "" : t.getDescription();
    }

    private static CategoryRuleDTO toDto(CategoryRule r) {
        return new CategoryRuleDTO(r.getId(), r.getPattern(), r.getCategory().getId(), r.getCategory().getName(), r.getCategory().getKind());
    }
}

package com.expence.expenceApi.dao;

import com.expence.expenceApi.model.finance.Transaction;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Read-only aggregates over the ledger. Native Postgres because JPQL cannot express
 * {@code to_char} month bucketing or {@code FILTER (WHERE ...)} aggregates portably.
 * Every query excludes transfer legs ({@code transfer_group_id IS NULL}): moving money
 * between accounts is neither income nor expense. For the same reason they leave out excluded
 * categories (card payments), which are a transfer imported as two separate rows. Date ranges are inclusive.
 *
 * <p>Extends the bare {@link Repository} marker, not {@code JpaRepository}: reports never
 * write, so no CRUD methods are exposed.
 */
public interface ReportRepository extends Repository<Transaction, UUID> {

	/**
	 * Every report reads the same rows: no transfer legs, no excluded categories (card payments), and each
	 * row sorted into a side. A categorised row goes where its category's kind says, so a refund filed under
	 * Shopping nets against Shopping. An uncategorised row goes by direction, except that money in on a
	 * credit card is a refund, so it reduces spending instead of counting as income.
	 */
	String ROWS = """
			FROM transactions t
			JOIN accounts a ON a.id = t.account_id
			LEFT JOIN categories c ON c.id = t.category_id
			CROSS JOIN LATERAL (SELECT CASE
			    WHEN c.id IS NOT NULL THEN c.kind
			    WHEN t.type = 'EXPENSE' OR a.type = 'CREDIT_CARD' THEN 'EXPENSE'
			    ELSE 'INCOME' END AS side) s
			WHERE t.transfer_group_id IS NULL AND NOT COALESCE(c.excluded, false)
			  AND t.occurred_on BETWEEN :from AND :to
			""";

	@Query(value = "SELECT COALESCE(SUM(t.amount), 0) " + ROWS + " AND s.side = 'INCOME'", nativeQuery = true)
	BigDecimal incomeBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

	/** Positive: purchases minus refunds. */
	@Query(value = "SELECT -COALESCE(SUM(t.amount), 0) " + ROWS + " AND s.side = 'EXPENSE'", nativeQuery = true)
	BigDecimal expensesBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

	/** Only months with activity; the service zero-fills the gaps. Aliases quoted so Postgres keeps their case. */
	@Query(value = """
			SELECT to_char(t.occurred_on, 'YYYY-MM') AS "month",
			       COALESCE(SUM(t.amount) FILTER (WHERE s.side = 'INCOME'), 0) AS "income",
			       -COALESCE(SUM(t.amount) FILTER (WHERE s.side = 'EXPENSE'), 0) AS "expenses"
			""" + ROWS + """
			GROUP BY 1
			ORDER BY 1
			""", nativeQuery = true)
	List<MonthlyTotalRow> monthlyTotals(@Param("from") LocalDate from, @Param("to") LocalDate to);

	/**
	 * Net per category on one side: spending is purchases minus refunds, so a month of returns can leave a
	 * category negative. Uncategorised rows come back as one row with a null id, named "Uncategorized".
	 */
	@Query(value = """
			SELECT c.id AS "categoryId", COALESCE(c.name, 'Uncategorized') AS "categoryName",
			       CASE WHEN :kind = 'EXPENSE' THEN -SUM(t.amount) ELSE SUM(t.amount) END AS "total"
			""" + ROWS + """
			  AND s.side = :kind
			GROUP BY c.id, c.name
			ORDER BY 3 DESC
			""", nativeQuery = true)
	List<CategoryTotalRow> categoryTotals(@Param("from") LocalDate from, @Param("to") LocalDate to,
			@Param("kind") String kind);
}

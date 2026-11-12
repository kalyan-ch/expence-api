package com.expence.expenceApi.dao;

import com.expence.expenceApi.model.finance.ItemStatus;
import com.expence.expenceApi.model.finance.MonthItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
public interface MonthItemRepository extends JpaRepository<MonthItem, UUID> {

	List<MonthItem> findAllByPlanMonthId(UUID planMonthId);

	/** How many months copied this recurring item; a used item can only be retired. */
	long countByRecurringItemId(UUID recurringItemId);

	boolean existsByPlanMonthId(UUID planMonthId);

	/** Marks paid, on their scheduled day, the bills whose scheduled payment day has come. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update MonthItem i set i.status = :paid, i.paidOn = i.scheduledOn
			where i.status = :pending and i.scheduledOn <= :today and i.amount is not null
			""")
	int payScheduled(@Param("today") LocalDate today, @Param("pending") ItemStatus pending, @Param("paid") ItemStatus paid);
}

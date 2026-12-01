package com.expence.expenceApi.dao;

import com.expence.expenceApi.model.finance.Subscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Set;
import java.util.UUID;

@Repository
public interface SubscriptionRepository extends JpaRepository<Subscription, UUID> {

	boolean existsByNameIgnoreCase(String name);

	boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

	/** Merchants the user said are not subscriptions. */
	@Query(value = "SELECT merchant_key FROM subscription_dismissals", nativeQuery = true)
	Set<String> dismissedKeys();

	@Modifying
	@Query(value = "INSERT INTO subscription_dismissals (merchant_key) VALUES (:key) ON CONFLICT DO NOTHING", nativeQuery = true)
	void dismiss(@Param("key") String key);
}

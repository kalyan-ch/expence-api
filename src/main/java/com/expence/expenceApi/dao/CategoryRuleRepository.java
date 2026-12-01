package com.expence.expenceApi.dao;

import com.expence.expenceApi.model.finance.CategoryRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface CategoryRuleRepository extends JpaRepository<CategoryRule, UUID> {

	Optional<CategoryRule> findByPattern(String pattern);
}

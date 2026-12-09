package com.expence.expenceApi.controller;

import com.expence.expenceApi.exception.NotFoundException;
import com.expence.expenceApi.model.finance.rest.CategoryRuleDTO;
import com.expence.expenceApi.model.finance.rest.CategoryRuleRequest;
import com.expence.expenceApi.model.finance.rest.MerchantDTO;
import com.expence.expenceApi.service.CategoryRuleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Merchant → category rules, and the uncategorised merchants waiting for one. */
@RestController
@RequestMapping("/api/category-rules")
@RequiredArgsConstructor
public class CategoryRuleController {

    private final CategoryRuleService categoryRuleService;

    @GetMapping
    public List<CategoryRuleDTO> list() {
        return categoryRuleService.list();
    }

    /** Creates the rule, or moves an existing pattern to the new category, and files matching uncategorised rows. */
    @PostMapping
    public CategoryRuleDTO.Saved save(@Valid @RequestBody CategoryRuleRequest request) {
        return categoryRuleService.save(request);
    }

    /**
     * Saves several rules at once, each in its own transaction as a single save would, so one bad row doesn't
     * undo the others: every row comes back with what it filed or why it failed.
     */
    @PostMapping("/batch")
    public List<CategoryRuleDTO.Filed> saveAll(@RequestBody List<CategoryRuleRequest> requests) {
        return requests.stream().map(r -> {
            try {
                return new CategoryRuleDTO.Filed(r.pattern(), r.categoryId(), categoryRuleService.save(r).applied(), null);
            } catch (IllegalArgumentException | NotFoundException e) {
                return new CategoryRuleDTO.Filed(r.pattern(), r.categoryId(), 0, e.getMessage());
            }
        }).toList();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        categoryRuleService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** Runs every rule over what's still uncategorised; returns how many it filed. */
    @PostMapping("/apply")
    public Map<String, Integer> apply() {
        return Map.of("applied", categoryRuleService.applyAll());
    }

    @GetMapping("/merchants")
    public List<MerchantDTO> merchants() {
        return categoryRuleService.merchants();
    }
}

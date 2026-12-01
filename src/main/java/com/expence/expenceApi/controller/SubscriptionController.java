package com.expence.expenceApi.controller;

import com.expence.expenceApi.model.finance.rest.SubscriptionDTO;
import com.expence.expenceApi.model.finance.rest.SubscriptionRequest;
import com.expence.expenceApi.service.SubscriptionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Subscriptions, and repeating charges suggested as ones to track. */
@RestController
@RequestMapping("/api/subscriptions")
@RequiredArgsConstructor
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    @GetMapping
    public List<SubscriptionDTO> list() {
        return subscriptionService.list();
    }

    @PostMapping
    public ResponseEntity<SubscriptionDTO> create(@Valid @RequestBody SubscriptionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(subscriptionService.create(request));
    }

    @PutMapping("/{id}")
    public SubscriptionDTO update(@PathVariable UUID id, @Valid @RequestBody SubscriptionRequest request) {
        return subscriptionService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        subscriptionService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/suggestions")
    public List<SubscriptionDTO.Suggestion> suggestions() {
        return subscriptionService.suggestions();
    }

    /** "Not a subscription": that merchant is never suggested again. */
    @PostMapping("/suggestions/dismiss")
    public ResponseEntity<Void> dismiss(@Valid @RequestBody Dismiss request) {
        subscriptionService.dismiss(request.key());
        return ResponseEntity.noContent().build();
    }

    public record Dismiss(@NotBlank String key) {}
}

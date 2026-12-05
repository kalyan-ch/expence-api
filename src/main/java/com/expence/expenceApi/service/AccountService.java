package com.expence.expenceApi.service;

import com.expence.expenceApi.dao.AccountBalanceRow;
import com.expence.expenceApi.dao.AccountRepository;
import com.expence.expenceApi.dao.TransactionRepository;
import com.expence.expenceApi.exception.ConflictException;
import com.expence.expenceApi.exception.NotFoundException;
import com.expence.expenceApi.model.finance.Account;
import com.expence.expenceApi.model.finance.AccountType;
import com.expence.expenceApi.model.finance.rest.AccountDTO;
import com.expence.expenceApi.model.finance.rest.AccountRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;

    @Transactional(readOnly = true)
    public List<AccountDTO> list() {
        Map<UUID, AccountBalanceRow> totals = transactionRepository.sumGroupedByAccount().stream()
                .collect(Collectors.toMap(AccountBalanceRow::getAccountId, r -> r));
        return accountRepository.findAll().stream()
                .map(a -> {
                    AccountBalanceRow row = totals.get(a.getId());
                    return row == null ? toDto(a, BigDecimal.ZERO, null) : toDto(a, row.getTotal(), row.getLastTransactionOn());
                })
                .sorted(Comparator.comparing(AccountDTO::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountDTO get(UUID id) {
        Account account = require(id);
        return toDto(account, transactionRepository.sumByAccountId(id), transactionRepository.lastTransactionOn(id));
    }

    @Transactional(readOnly = true)
    public Account require(UUID id) {
        return accountRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Account not found"));
    }

    /** Keeping an item's current account is always allowed, even if it stopped being a payment account. */
    @Transactional(readOnly = true)
    public Account requirePayment(UUID id, Account current) {
        if (current != null && current.getId().equals(id)) return current;
        Account account = require(id);
        if (!account.isPaymentAccount()) {
            throw new IllegalArgumentException("'" + account.getName() + "' is not a payment account");
        }
        return account;
    }

    /**
     * The credit card account a card payment pays into: the one asked for, else the current one, else the card
     * account named after the bill, created if there isn't one.
     */
    @Transactional
    public Account requireCard(UUID id, Account current, String billName) {
        if (id == null && current != null) return current;
        Account account = id != null ? require(id) : accountRepository.findByNameIgnoreCase(billName)
                .orElseGet(() -> accountRepository.save(Account.builder().name(billName).type(AccountType.CREDIT_CARD)
                        .openingBalance(BigDecimal.ZERO).paymentAccount(false).build()));
        if (account.getType() != AccountType.CREDIT_CARD) {
            throw new IllegalArgumentException("'" + account.getName() + "' is not a credit card account");
        }
        return account;
    }

    /** The checking accounts bills are paid from: each gets a row on every month's sheet. */
    @Transactional(readOnly = true)
    public List<Account> paymentAccounts() {
        return accountRepository.findAllByPaymentAccountTrue();
    }

    @Transactional(readOnly = true)
    public BigDecimal totalBalance() {
        return list().stream()
                .map(AccountDTO::getBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional
    public AccountDTO create(AccountRequest request) {
        String name = request.getName().trim();
        if (accountRepository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("An account named '" + name.toLowerCase() + "' already exists");
        }
        Account account = Account.builder()
                .name(name)
                .type(request.getType())
                .openingBalance(request.getOpeningBalance())
                .paymentAccount(Boolean.TRUE.equals(request.getPaymentAccount()))
                .build();
        account = accountRepository.save(account);
        return toDto(account, BigDecimal.ZERO, null);
    }

    @Transactional
    public AccountDTO update(UUID id, AccountRequest request) {
        Account account = require(id);
        String name = request.getName().trim();
        if (accountRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("An account named '" + name.toLowerCase() + "' already exists");
        }
        account.setName(name);
        account.setType(request.getType());
        account.setOpeningBalance(request.getOpeningBalance());
        account.setPaymentAccount(Boolean.TRUE.equals(request.getPaymentAccount()));
        account = accountRepository.save(account);
        return toDto(account, transactionRepository.sumByAccountId(id), transactionRepository.lastTransactionOn(id));
    }

    @Transactional
    public void delete(UUID id) {
        Account account = require(id);
        long count = transactionRepository.countByAccountId(id);
        if (count > 0) {
            String noun = count == 1 ? "transaction" : "transactions";
            throw new ConflictException("Account '" + account.getName() + "' has " + count + " " + noun + " and cannot be deleted");
        }
        accountRepository.delete(account);
    }

    private static AccountDTO toDto(Account account, BigDecimal sum, LocalDate lastTransactionOn) {
        BigDecimal opening = account.getOpeningBalance() != null ? account.getOpeningBalance() : BigDecimal.ZERO;
        return AccountDTO.builder()
                .id(account.getId())
                .name(account.getName())
                .type(account.getType())
                .openingBalance(opening)
                .balance(opening.add(sum))
                .paymentAccount(account.isPaymentAccount())
                .lastTransactionOn(lastTransactionOn)
                .build();
    }
}

package com.bank.ledger;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Double-entry bookkeeping ledger.
 * Rule: every transaction creates exactly 1 DEBIT + 1 CREDIT entry.
 * Sum of all entries must always equal ZERO — any deviation = bug.
 *
 * Generated with Claude Code using fintech-core/rules/money-handling.md
 */
@Service
@RequiredArgsConstructor
public class DoubleEntryLedger {

    private final LedgerEntryRepository entryRepository;
    private final AccountRepository accountRepository;

    @Transactional
    public void recordTransfer(UUID fromAccountId, UUID toAccountId, Money amount, UUID paymentRef) {
        validatePositiveAmount(amount);

        String correlationId = UUID.randomUUID().toString();

        // DEBIT: money leaves source account
        LedgerEntry debit = LedgerEntry.builder()
            .id(UUID.randomUUID())
            .correlationId(correlationId)
            .accountId(fromAccountId)
            .entryType(EntryType.DEBIT)
            .amount(amount)
            .paymentRef(paymentRef)
            .postedAt(Instant.now())
            .description("Transfer out to " + toAccountId)
            .build();

        // CREDIT: money enters destination account
        LedgerEntry credit = LedgerEntry.builder()
            .id(UUID.randomUUID())
            .correlationId(correlationId)
            .accountId(toAccountId)
            .entryType(EntryType.CREDIT)
            .amount(amount)
            .paymentRef(paymentRef)
            .postedAt(Instant.now())
            .description("Transfer in from " + fromAccountId)
            .build();

        entryRepository.saveAll(List.of(debit, credit));

        // Verify double-entry invariant (debit + credit must net to zero)
        assertBalanced(correlationId);
    }

    @Transactional
    public void recordFee(UUID accountId, Money feeAmount, UUID paymentRef, String feeType) {
        String correlationId = UUID.randomUUID().toString();

        // DEBIT: fee charged to customer account
        LedgerEntry customerDebit = LedgerEntry.builder()
            .id(UUID.randomUUID())
            .correlationId(correlationId)
            .accountId(accountId)
            .entryType(EntryType.DEBIT)
            .amount(feeAmount)
            .paymentRef(paymentRef)
            .description(feeType + " fee")
            .postedAt(Instant.now())
            .build();

        // CREDIT: fee goes to bank's revenue account
        LedgerEntry revenueCredit = LedgerEntry.builder()
            .id(UUID.randomUUID())
            .correlationId(correlationId)
            .accountId(getBankRevenueAccountId())
            .entryType(EntryType.CREDIT)
            .amount(feeAmount)
            .paymentRef(paymentRef)
            .description(feeType + " fee revenue")
            .postedAt(Instant.now())
            .build();

        entryRepository.saveAll(List.of(customerDebit, revenueCredit));
        assertBalanced(correlationId);
    }

    public Money getBalance(UUID accountId) {
        // Balance = sum(credits) - sum(debits)
        // Rebuild from event log — immutable, auditable, replayable
        return entryRepository.findByAccountId(accountId)
            .stream()
            .map(entry -> entry.getEntryType() == EntryType.CREDIT
                ? entry.getAmount()
                : entry.getAmount().negate())
            .reduce(Money.zero(Currency.USD), Money::add);
    }

    private void assertBalanced(String correlationId) {
        List<LedgerEntry> entries = entryRepository.findByCorrelationId(correlationId);
        Money net = entries.stream()
            .map(e -> e.getEntryType() == EntryType.DEBIT
                ? e.getAmount().negate()
                : e.getAmount())
            .reduce(Money.zero(Currency.USD), Money::add);

        if (!net.isZero()) {
            throw new LedgerImbalanceException(
                "Ledger imbalance detected! correlationId=" + correlationId + " net=" + net
            );
        }
    }

    private void validatePositiveAmount(Money amount) {
        if (amount.isNegativeOrZero()) {
            throw new IllegalArgumentException("Transfer amount must be positive: " + amount);
        }
    }

    private UUID getBankRevenueAccountId() {
        return accountRepository.findBankRevenueAccount().getId();
    }
}

# Event Sourcing & Reconciliation - Financial Systems

> Trong finance: "source of truth" phải là immutable event log.
> State có thể rebuild từ events. Events KHÔNG BAO GIỜ được xóa/sửa.

---

## 1. Event Sourcing Pattern

### Tại sao finance cần Event Sourcing?

```
Traditional (mutable state):
  Account balance = $1000  → Update → $800
  → KHÔNG biết tại sao balance = $800
  → KHÔNG thể audit
  → KHÔNG thể rollback

Event Sourcing (immutable events):
  Event 1: AccountOpened(amount=$0)
  Event 2: Deposited(amount=$1500)
  Event 3: Withdrawn(amount=$200)
  Event 4: TransferOut(amount=$500)
  → Current balance = $0 + $1500 - $200 - $500 = $800
  → BIẾT chính xác mọi thay đổi
  → CÓ THỂ audit, replay, rollback
```

### Implementation

```java
@Entity
@Table(name = "account_events")
public class AccountEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "event_type", nullable = false)
    @Enumerated(EnumType.STRING)
    private EventType eventType;        // DEPOSIT, WITHDRAWAL, TRANSFER, FEE, REVERSAL

    @Column(precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "balance_after", precision = 19, scale = 4)
    private BigDecimal balanceAfter;    // Snapshot for fast reads

    @Column(name = "reference_id")
    private String referenceId;         // External reference

    @Column(name = "metadata", columnDefinition = "JSON")
    private String metadata;            // Additional context

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    // Events are IMMUTABLE - no setters for amount, type, etc.
}
```

```java
@Service
@Transactional
public class AccountEventService {

    /**
     * Append event and update materialized balance.
     * Event log is the source of truth.
     */
    public AccountEvent recordEvent(Long accountId, EventType type,
                                     BigDecimal amount, String reference) {
        // Get current balance from latest event
        BigDecimal currentBalance = eventRepo
            .findLatestBalance(accountId)
            .orElse(BigDecimal.ZERO);

        // Calculate new balance
        BigDecimal newBalance = switch (type) {
            case DEPOSIT, REVERSAL_CREDIT -> currentBalance.add(amount);
            case WITHDRAWAL, FEE, TRANSFER_OUT -> {
                BigDecimal result = currentBalance.subtract(amount);
                if (result.compareTo(BigDecimal.ZERO) < 0) {
                    throw new InsufficientBalanceException(accountId, currentBalance, amount);
                }
                yield result;
            }
            default -> currentBalance;
        };

        // Create immutable event
        AccountEvent event = new AccountEvent();
        event.setAccountId(accountId);
        event.setEventType(type);
        event.setAmount(amount);
        event.setBalanceAfter(newBalance);
        event.setReferenceId(reference);
        event.setCreatedAt(LocalDateTime.now());
        event.setCreatedBy(SecurityContext.getCurrentUser());

        return eventRepo.save(event);
    }

    /**
     * Rebuild balance from events (verification / audit).
     */
    public BigDecimal rebuildBalance(Long accountId) {
        List<AccountEvent> events = eventRepo.findAllByAccountIdOrderById(accountId);
        return events.stream()
            .reduce(BigDecimal.ZERO,
                (balance, event) -> switch (event.getEventType()) {
                    case DEPOSIT, REVERSAL_CREDIT -> balance.add(event.getAmount());
                    case WITHDRAWAL, FEE, TRANSFER_OUT -> balance.subtract(event.getAmount());
                    default -> balance;
                },
                BigDecimal::add
            );
    }
}
```

---

## 2. Reconciliation (Đối soát)

### Tại sao cần Reconciliation?

```
Hệ thống của ta nói: Customer A balance = $1000
Bank/Stripe nói: Customer A balance = $1005
→ Chênh lệch $5 → CẦN PHẢI TÌM VÀ FIX

Reconciliation = So sánh data giữa 2+ hệ thống, tìm discrepancy, resolve.
```

### Three-Way Reconciliation

```
┌──────────┐     ┌──────────┐     ┌──────────┐
│ Our DB    │ ←→  │ Payment   │ ←→  │ Bank      │
│ (Ledger)  │     │ Gateway   │     │ Statement │
└──────────┘     └──────────┘     └──────────┘
     ↓                ↓                ↓
     └────────── RECONCILE ──────────┘
                     │
              ┌──────▼──────┐
              │ Discrepancy  │
              │ Report       │
              └─────────────┘
```

### Implementation

```java
@Service
@Slf4j
public class ReconciliationService {

    /**
     * Daily reconciliation job.
     * Compare our ledger with payment gateway records.
     */
    @Scheduled(cron = "0 0 2 * * *")  // 2 AM daily
    public ReconciliationReport reconcileDaily() {
        LocalDate yesterday = LocalDate.now().minusDays(1);
        log.info("Starting reconciliation for date={}", yesterday);

        // 1. Get our records
        List<Transaction> ourRecords = transactionRepo
            .findBySettlementDate(yesterday);

        // 2. Get gateway records
        List<GatewayTransaction> gatewayRecords = paymentGateway
            .getSettlements(yesterday);

        // 3. Match records
        ReconciliationReport report = new ReconciliationReport(yesterday);

        Map<String, Transaction> ourMap = ourRecords.stream()
            .collect(Collectors.toMap(Transaction::getExternalId, t -> t));

        Map<String, GatewayTransaction> gwMap = gatewayRecords.stream()
            .collect(Collectors.toMap(GatewayTransaction::getId, t -> t));

        // 4. Find discrepancies
        for (var entry : ourMap.entrySet()) {
            GatewayTransaction gwTxn = gwMap.get(entry.getKey());
            if (gwTxn == null) {
                report.addDiscrepancy(Discrepancy.MISSING_IN_GATEWAY, entry.getValue());
            } else if (!amountsMatch(entry.getValue().getAmount(), gwTxn.getAmount())) {
                report.addDiscrepancy(Discrepancy.AMOUNT_MISMATCH, entry.getValue(), gwTxn);
            } else {
                report.addMatched(entry.getValue());
            }
            gwMap.remove(entry.getKey());
        }

        // Remaining in gwMap = exists in gateway but not in our DB
        for (var gwTxn : gwMap.values()) {
            report.addDiscrepancy(Discrepancy.MISSING_IN_OUR_SYSTEM, gwTxn);
        }

        // 5. Alert if discrepancies found
        if (report.hasDiscrepancies()) {
            log.warn("Reconciliation found {} discrepancies for date={}",
                report.getDiscrepancyCount(), yesterday);
            alertService.warn("Reconciliation discrepancies found", report);
        }

        reconciliationReportRepo.save(report);
        return report;
    }

    private boolean amountsMatch(BigDecimal ours, BigDecimal theirs) {
        // Allow tiny tolerance for rounding differences
        return ours.subtract(theirs).abs().compareTo(new BigDecimal("0.01")) <= 0;
    }
}
```

### Discrepancy Types

```java
public enum Discrepancy {
    MISSING_IN_GATEWAY,       // We have it, gateway doesn't
    MISSING_IN_OUR_SYSTEM,    // Gateway has it, we don't
    AMOUNT_MISMATCH,          // Both have it, amounts differ
    STATUS_MISMATCH,          // Both have it, status differs
    DUPLICATE_DETECTED,       // Same transaction appears twice
    TIMING_DIFFERENCE         // Settlement date mismatch
}
```

---

## 3. State Machine for Transaction Status

```java
public enum TransactionStatus {
    INITIATED,          // Created, not yet processed
    PENDING,            // Submitted to gateway
    PROCESSING,         // Gateway is processing
    COMPLETED,          // Successfully settled
    FAILED,             // Processing failed
    REVERSED,           // Reversed after completion
    DISPUTED,           // Customer dispute
    REFUNDED;           // Refunded

    // Valid transitions
    private static final Map<TransactionStatus, Set<TransactionStatus>> TRANSITIONS = Map.of(
        INITIATED,   Set.of(PENDING, FAILED),
        PENDING,     Set.of(PROCESSING, FAILED),
        PROCESSING,  Set.of(COMPLETED, FAILED),
        COMPLETED,   Set.of(REVERSED, DISPUTED, REFUNDED),
        FAILED,      Set.of(INITIATED),           // Retry
        DISPUTED,    Set.of(REVERSED, COMPLETED),  // Resolve dispute
        REVERSED,    Set.of(),                     // Terminal
        REFUNDED,    Set.of()                      // Terminal
    );

    public boolean canTransitionTo(TransactionStatus target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
```

```java
@Service
public class TransactionStateMachine {

    @Transactional
    public void transition(Long txnId, TransactionStatus newStatus, String reason) {
        Transaction txn = txnRepo.findById(txnId)
            .orElseThrow(() -> new NotFoundException("Transaction", txnId));

        if (!txn.getStatus().canTransitionTo(newStatus)) {
            throw new InvalidStateTransitionException(
                txn.getStatus(), newStatus,
                String.format("Cannot transition %s → %s for txn %d",
                    txn.getStatus(), newStatus, txnId)
            );
        }

        TransactionStatus oldStatus = txn.getStatus();
        txn.setStatus(newStatus);
        txn.setStatusReason(reason);
        txn.setUpdatedAt(LocalDateTime.now());
        txnRepo.save(txn);

        // Publish event for downstream consumers
        eventPublisher.publish(new TransactionStatusChangedEvent(
            txnId, oldStatus, newStatus, reason
        ));

        log.info("Transaction status changed: txnId={}, {} → {}, reason={}",
            txnId, oldStatus, newStatus, reason);
    }
}
```

---

## Checklist

- [ ] Event log là source of truth, immutable
- [ ] Balance có thể rebuild từ events
- [ ] Reconciliation chạy daily (ít nhất)
- [ ] Discrepancies được alert + investigate
- [ ] State machine enforce valid transitions
- [ ] Mọi state change publish event
- [ ] Terminal states không thể transition

# Transaction Safety & Idempotency (CRITICAL)

> Trong finance: transaction chạy 2 lần = khách mất tiền 2 lần.
> Idempotency không phải nice-to-have, mà là MANDATORY.

---

## 1. Idempotency Pattern

### Concept

```
Client gửi request lần 1 → Server xử lý → 200 OK
Client retry (network timeout) → Server nhận lại → PHẢI trả cùng kết quả, KHÔNG xử lý lại
```

### Implementation: Idempotency Key

```java
@Entity
@Table(name = "idempotency_keys", indexes = {
    @Index(name = "uk_idemp_key", columnList = "idempotency_key", unique = true)
})
public class IdempotencyRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, length = 64)
    private String idempotencyKey;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "response_body", columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;   // TTL: 24h-72h
}
```

```java
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final IdempotencyRepository repo;

    /**
     * Execute operation idempotently.
     * If same key was processed before, return cached result.
     */
    @Transactional
    public <T> T executeIdempotent(String key, Supplier<T> operation) {
        // 1. Check if already processed
        Optional<IdempotencyRecord> existing = repo.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            log.info("Idempotent hit: key={}", key);
            return deserialize(existing.get().getResponseBody());
        }

        // 2. Execute operation
        T result = operation.get();

        // 3. Store result
        IdempotencyRecord record = new IdempotencyRecord();
        record.setIdempotencyKey(key);
        record.setResponseBody(serialize(result));
        record.setCreatedAt(LocalDateTime.now());
        record.setExpiresAt(LocalDateTime.now().plusHours(72));
        repo.save(record);

        return result;
    }
}
```

### API Layer

```java
@PostMapping("/api/v2/payments")
public ResponseEntity<PaymentResponse> createPayment(
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @Valid @RequestBody PaymentRequest request) {

    PaymentResponse result = idempotencyService.executeIdempotent(
        idempotencyKey,
        () -> paymentService.processPayment(request)
    );

    return ResponseEntity.ok(result);
}
```

---

## 2. Double-Entry Bookkeeping (Sổ kép)

> Mỗi transaction PHẢI có ít nhất 2 entries: 1 debit + 1 credit.
> Tổng debit = Tổng credit. LUÔN LUÔN.

```java
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {
    @Id
    private Long id;

    @Column(name = "transaction_id", nullable = false)
    private String transactionId;          // Group entries

    @Enumerated(EnumType.STRING)
    private EntryType type;                // DEBIT or CREDIT

    @Embedded
    private Money amount;                  // Always positive

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "description")
    private String description;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
```

```java
@Service
@Transactional
public class LedgerService {

    /**
     * Transfer money between accounts.
     * MUST create balanced entries (debit = credit).
     */
    public void transfer(Long fromAccount, Long toAccount, Money amount, String txnId) {
        // Debit source (tiền ra)
        createEntry(txnId, fromAccount, EntryType.DEBIT, amount, "Transfer out");

        // Credit destination (tiền vào)
        createEntry(txnId, toAccount, EntryType.CREDIT, amount, "Transfer in");

        // Verify balance
        assertBalanced(txnId);
    }

    private void assertBalanced(String txnId) {
        BigDecimal debits = repo.sumByTransactionAndType(txnId, DEBIT);
        BigDecimal credits = repo.sumByTransactionAndType(txnId, CREDIT);
        if (debits.compareTo(credits) != 0) {
            throw new UnbalancedTransactionException(txnId, debits, credits);
        }
    }
}
```

---

## 3. Distributed Transaction: Saga Pattern

> Microservices KHÔNG dùng được 2PC (2-phase commit).
> Dùng Saga: mỗi step có compensating action.

```
Payment Flow (Saga):

Step 1: Reserve inventory     → Compensate: Release inventory
Step 2: Charge payment        → Compensate: Refund payment
Step 3: Create order          → Compensate: Cancel order
Step 4: Send notification     → (no compensation needed)
```

```java
@Service
@Slf4j
public class PaymentSaga {

    public void executePayment(PaymentRequest request) {
        String sagaId = UUID.randomUUID().toString();

        try {
            // Step 1
            inventoryService.reserve(sagaId, request.getItems());

            // Step 2
            paymentService.charge(sagaId, request.getAmount());

            // Step 3
            orderService.create(sagaId, request);

            // Step 4
            notificationService.send(request.getCustomerId(), "Payment success");

        } catch (Exception e) {
            log.error("Saga failed at sagaId={}: {}", sagaId, e.getMessage());
            compensate(sagaId, e);
            throw new PaymentFailedException(sagaId, e);
        }
    }

    private void compensate(String sagaId, Exception original) {
        // Compensate in REVERSE order
        tryCompensate(() -> orderService.cancel(sagaId));
        tryCompensate(() -> paymentService.refund(sagaId));
        tryCompensate(() -> inventoryService.release(sagaId));
    }

    private void tryCompensate(Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.error("Compensation failed: {}", e.getMessage());
            // Alert ops team - manual intervention needed
            alertService.critical("Compensation failed", e);
        }
    }
}
```

---

## 4. Optimistic Locking (Tránh race condition)

```java
@Entity
public class Account {
    @Id
    private Long id;

    @Column(precision = 19, scale = 4)
    private BigDecimal balance;

    @Version                              // Optimistic lock
    private Long version;
}
```

```java
@Service
public class AccountService {

    @Retryable(value = OptimisticLockException.class, maxAttempts = 3)
    @Transactional
    public void debit(Long accountId, BigDecimal amount) {
        Account account = accountRepo.findById(accountId)
            .orElseThrow(() -> new AccountNotFoundException(accountId));

        if (account.getBalance().compareTo(amount) < 0) {
            throw new InsufficientBalanceException(accountId, account.getBalance(), amount);
        }

        account.setBalance(account.getBalance().subtract(amount));
        accountRepo.save(account);  // @Version tự kiểm tra concurrent update
    }
}
```

---

## 5. Audit Trail (Bắt buộc trong finance)

```java
@Entity
@Table(name = "audit_log")
public class AuditLog {
    @Id
    private Long id;

    private String entityType;        // "Payment", "Account"
    private Long entityId;
    private String action;            // "CREATE", "UPDATE", "DELETE"
    private String oldValue;          // JSON snapshot before
    private String newValue;          // JSON snapshot after
    private String changedBy;         // User/system ID
    private String ipAddress;
    private LocalDateTime changedAt;
    private String reason;            // Why this change was made
}
```

```java
@Aspect
@Component
public class AuditAspect {

    @Around("@annotation(Audited)")
    public Object audit(ProceedingJoinPoint joinPoint) throws Throwable {
        // Capture before state
        Object[] args = joinPoint.getArgs();
        String beforeState = captureState(args);

        // Execute
        Object result = joinPoint.proceed();

        // Capture after state and log
        String afterState = captureState(result);
        auditLogService.log(beforeState, afterState, getCurrentUser());

        return result;
    }
}
```

---

## Checklist cho mỗi financial transaction

- [ ] Idempotency key required trên API
- [ ] Double-entry balanced (debit = credit)
- [ ] Optimistic locking trên balance updates
- [ ] Saga compensation cho distributed flows
- [ ] Audit trail ghi nhận mọi thay đổi
- [ ] Dead letter queue cho failed events
- [ ] Reconciliation job chạy daily
- [ ] Amount validation: positive, within limits, correct precision

# Skill: Test Generation

Generate comprehensive test cases cho banking/financial code — unit tests, integration tests, và edge cases quan trọng.

## Trigger

```
/test-generation PaymentService.java
/test-generation "idempotent payment API"
/test-generation [paste method cần test]
```

## Test Strategy cho Banking Code

```
Unit Tests        → Business logic, pure functions, validation rules
Integration Tests → Service + DB, Service + external API (mocked)
Contract Tests    → API response format matches OpenAPI spec
E2E Tests         → Critical payment flows (dùng staging env)
```

## Workflow

### 1. Analyze Code Under Test

- Identify: inputs, outputs, side effects
- Map: happy path, error paths, edge cases
- Find: external dependencies (DB, API, clock, UUID)
- Check: concurrency concerns

### 2. Generate Test Categories

#### A. Happy Path Tests
```java
@Test
void processPayment_success_createsDoubleEntryLedger() { ... }

@Test
void processPayment_success_returnsPaymentResult() { ... }
```

#### B. Input Validation Tests
```java
@Test
void processPayment_nullAmount_throwsValidationException() { ... }

@Test
void processPayment_negativeAmount_throwsValidationException() { ... }

@Test
void processPayment_zeroCurrency_throwsValidationException() { ... }
```

#### C. Business Rule Tests
```java
@Test
void processPayment_insufficientFunds_throwsInsufficientFundsException() { ... }

@Test
void processPayment_exceedsDailyLimit_throwsLimitExceededException() { ... }

@Test
void processPayment_frozenAccount_throwsAccountFrozenException() { ... }
```

#### D. Idempotency Tests (Critical cho banking)
```java
@Test
void processPayment_duplicateIdempotencyKey_returnsCachedResult() {
    // Same key, same input → same result, no duplicate charge
}

@Test
void processPayment_sameKeyDifferentInput_throwsConflictException() {
    // Same key, different amount → 409 Conflict
}

@Test
void processPayment_concurrentDuplicateRequests_processedOnlyOnce() {
    // Race condition: 2 threads, same key, same time → exactly 1 charge
}
```

#### E. Failure & Recovery Tests
```java
@Test
void processPayment_gatewayTimeout_statusIsProcessing() {
    // Timeout → PROCESSING, not FAILED (unknown state)
}

@Test
void processPayment_gatewayTimeout_doesNotCacheResult() {
    // Timeout → NOT cached, allow retry
}

@Test
void processPayment_dbFailAfterGatewayCharge_triggersCompensation() {
    // DB fail after charge → must refund gateway
}
```

#### F. Money Precision Tests (Banking-critical)
```java
@Test
void calculateFee_percentageFee_correctRounding() {
    // 1% of $19.99 = $0.20 (HALF_UP), not $0.1999
}

@Test
void calculateTotal_multipleItems_noFloatingPointError() {
    // 0.1 + 0.2 = 0.3, not 0.30000000000000004
}

@Test
void transfer_largePrecision_maintainsPrecision() {
    // $1,000,000.99 transfers correctly
}
```

### 3. Test Template (JUnit 5 + Mockito)

```java
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock private PaymentRepository paymentRepository;
    @Mock private IdempotencyKeyRepository idempotencyKeyRepository;
    @Mock private DoubleEntryLedger ledger;
    @Mock private PaymentGatewayClient gatewayClient;
    @Mock private AuditLogger auditLogger;

    @InjectMocks private IdempotentPaymentService paymentService;

    // ── HAPPY PATH ──────────────────────────────────────────────────

    @Test
    @DisplayName("Successful payment creates ledger entry and audit log")
    void processPayment_success_createsLedgerEntryAndAuditLog() {
        // Arrange
        String idempotencyKey = UUID.randomUUID().toString();
        PaymentRequest request = PaymentRequest.builder()
            .from(UUID.fromString("acc-001"))
            .to(UUID.fromString("acc-002"))
            .amount(Money.of("100.00", Currency.USD))
            .build();

        when(idempotencyKeyRepository.findByKey(idempotencyKey))
            .thenReturn(Optional.empty());
        when(gatewayClient.charge(any()))
            .thenReturn(GatewayResponse.success("ext-ref-123"));

        // Act
        PaymentResult result = paymentService.processPayment(request, idempotencyKey);

        // Assert
        assertThat(result.isSuccess()).isTrue();
        verify(ledger).recordTransfer(
            eq(request.getFrom()),
            eq(request.getTo()),
            eq(request.getAmount()),
            any(UUID.class)
        );
        verify(auditLogger).log(eq(AuditEvent.PAYMENT_COMPLETED), any());
    }

    // ── IDEMPOTENCY ─────────────────────────────────────────────────

    @Test
    @DisplayName("Duplicate request returns cached result without re-charging")
    void processPayment_duplicateKey_returnsCachedResultWithoutCharge() {
        // Arrange
        String idempotencyKey = "existing-key-123";
        PaymentResult cachedResult = PaymentResult.success(UUID.randomUUID(), "ext-ref-456");

        when(idempotencyKeyRepository.findByKey(idempotencyKey))
            .thenReturn(Optional.of(
                IdempotencyRecord.builder().cachedResult(cachedResult).build()
            ));

        // Act
        PaymentResult result = paymentService.processPayment(new PaymentRequest(), idempotencyKey);

        // Assert
        assertThat(result).isEqualTo(cachedResult);
        verifyNoInteractions(gatewayClient); // ← Không charge lần 2!
        verifyNoInteractions(ledger);
    }

    // ── GATEWAY TIMEOUT ─────────────────────────────────────────────

    @Test
    @DisplayName("Gateway timeout sets status PROCESSING and does not cache result")
    void processPayment_gatewayTimeout_statusProcessingNotCached() {
        // Arrange
        String idempotencyKey = UUID.randomUUID().toString();
        when(idempotencyKeyRepository.findByKey(idempotencyKey))
            .thenReturn(Optional.empty());
        when(gatewayClient.charge(any()))
            .thenThrow(new GatewayTimeoutException("timeout"));

        // Act
        PaymentResult result = paymentService.processPayment(new PaymentRequest(), idempotencyKey);

        // Assert
        assertThat(result.getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        // Timeout result NOT cached — allow client to retry
        verify(idempotencyKeyRepository, never()).save(any());
    }

    // ── MONEY PRECISION ─────────────────────────────────────────────

    @Test
    @DisplayName("Fee calculation uses HALF_UP rounding, not float arithmetic")
    void calculateFee_onePercent_roundsCorrectly() {
        BigDecimal amount = new BigDecimal("19.99");
        BigDecimal feeRate = new BigDecimal("0.01"); // 1%

        BigDecimal fee = amount.multiply(feeRate)
            .setScale(2, RoundingMode.HALF_UP);

        // 19.99 × 0.01 = 0.1999 → HALF_UP → 0.20
        assertThat(fee).isEqualByComparingTo(new BigDecimal("0.20"));
        // NOT 0.1999 or 0.19 or 0.2 (scale-unsafe)
    }
}
```

### 4. Integration Test Template

```java
@SpringBootTest
@Transactional
class PaymentServiceIntegrationTest {

    @Autowired private IdempotentPaymentService paymentService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private LedgerEntryRepository ledgerRepository;

    @MockBean private PaymentGatewayClient gatewayClient; // Mock external

    @Test
    @DisplayName("End-to-end: payment creates balanced ledger entries")
    void processPayment_createsBalancedLedgerEntries() {
        // Arrange
        when(gatewayClient.charge(any())).thenReturn(GatewayResponse.success("ext-123"));

        // Act
        paymentService.processPayment(
            PaymentRequest.of("acc-A", "acc-B", Money.usd("100.00")),
            "idem-key-001"
        );

        // Assert DB state
        List<LedgerEntry> entries = ledgerRepository.findAll();
        assertThat(entries).hasSize(2); // 1 debit + 1 credit

        BigDecimal net = entries.stream()
            .map(e -> e.getType() == DEBIT ? e.getAmount().negate() : e.getAmount())
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertThat(net).isEqualByComparingTo(BigDecimal.ZERO); // Balanced!
    }
}
```

## Test Coverage Requirements (Banking)

```
Minimum coverage targets:
- Service layer: 90%+ line coverage
- Domain logic (Money calculations): 100%
- Payment flow: E2E test for every status transition
- Error paths: test every Exception type

Must-have test scenarios:
[ ] Concurrent duplicate requests (race condition)
[ ] Network timeout (gateway)
[ ] DB failure after external call
[ ] BigDecimal precision (0.1 + 0.2, large numbers)
[ ] Currency mismatch
[ ] Idempotency: same key → same result
[ ] All payment status transitions
```

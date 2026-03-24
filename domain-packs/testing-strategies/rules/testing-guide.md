# Testing Strategies - From Unit to Production

> "Untested code is broken code" - nhưng over-testing cũng tốn thời gian.
> Biết test GÌ, test ở ĐÂU, và KHÔNG cần test gì.

---

## 1. Testing Pyramid

```
        /  E2E  \         ← Few: Slow, expensive, flaky
       / Integr. \        ← Some: DB, API, external services
      /   Unit    \       ← Many: Fast, cheap, isolated
     /______________\

Ratio: 70% Unit : 20% Integration : 10% E2E
```

---

## 2. Unit Testing (Mockito + JUnit 5)

### Service Layer Test

```java
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepo;
    @Mock
    private PaymentService paymentService;
    @Mock
    private InventoryService inventoryService;

    @InjectMocks
    private OrderService orderService;

    @Test
    void createOrder_success() {
        // Given
        OrderRequest request = OrderRequest.builder()
            .customerId(1L)
            .items(List.of(new OrderItem("SKU-001", 2, new BigDecimal("29.99"))))
            .build();

        when(inventoryService.hasStock("SKU-001", 2)).thenReturn(true);
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(100L);
            return o;
        });

        // When
        Order result = orderService.createOrder(request);

        // Then
        assertThat(result.getId()).isEqualTo(100L);
        assertThat(result.getStatus()).isEqualTo(OrderStatus.CREATED);
        verify(inventoryService).reserve("SKU-001", 2);
        verify(orderRepo).save(any(Order.class));
    }

    @Test
    void createOrder_outOfStock_throwsException() {
        OrderRequest request = OrderRequest.builder()
            .customerId(1L)
            .items(List.of(new OrderItem("SKU-001", 100)))
            .build();

        when(inventoryService.hasStock("SKU-001", 100)).thenReturn(false);

        assertThatThrownBy(() -> orderService.createOrder(request))
            .isInstanceOf(OutOfStockException.class)
            .hasMessageContaining("SKU-001");

        verify(orderRepo, never()).save(any());
    }
}
```

### Testing BigDecimal (Finance CRITICAL)

```java
@Test
void calculateTotal_precisionCorrect() {
    // BigDecimal precision tests - CRITICAL for finance
    BigDecimal price = new BigDecimal("19.99");
    BigDecimal qty = BigDecimal.valueOf(3);
    BigDecimal expected = new BigDecimal("59.97");

    BigDecimal result = price.multiply(qty);

    // Use compareTo, NOT equals (equals checks scale too)
    assertThat(result.compareTo(expected)).isZero();
}

@Test
void calculateTotal_roundingCorrect() {
    BigDecimal subtotal = new BigDecimal("100.00");
    BigDecimal taxRate = new BigDecimal("0.0725"); // 7.25%
    BigDecimal expectedTax = new BigDecimal("7.25");

    BigDecimal tax = subtotal.multiply(taxRate)
        .setScale(2, RoundingMode.HALF_UP);

    assertThat(tax.compareTo(expectedTax)).isZero();
}

@Test
void splitPayment_noMoneyLost() {
    // Splitting $100 into 3 parts: ensure no cents lost
    BigDecimal total = new BigDecimal("100.00");
    int parts = 3;

    BigDecimal each = total.divide(BigDecimal.valueOf(parts), 2, RoundingMode.DOWN);
    BigDecimal remainder = total.subtract(each.multiply(BigDecimal.valueOf(parts)));

    // each = $33.33, remainder = $0.01
    BigDecimal reassembled = each.multiply(BigDecimal.valueOf(parts)).add(remainder);
    assertThat(reassembled.compareTo(total)).isZero(); // No money lost!
}
```

---

## 3. Integration Testing

### Database Test (Testcontainers)

```java
@SpringBootTest
@Testcontainers
class OrderRepositoryIntegrationTest {

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0")
        .withDatabaseName("testdb");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    private OrderRepository orderRepo;

    @Test
    void findByCustomerId_returnsOrders() {
        // Given
        Order order = new Order();
        order.setCustomerId(1L);
        order.setStatus(OrderStatus.CREATED);
        orderRepo.save(order);

        // When
        List<Order> results = orderRepo.findByCustomerId(1L);

        // Then
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getCustomerId()).isEqualTo(1L);
    }
}
```

### API Test (MockMvc)

```java
@WebMvcTest(OrderController.class)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrderService orderService;

    @Test
    void createOrder_returns201() throws Exception {
        OrderResponse response = OrderResponse.builder()
            .id(1L).orderCode("ORD-001").status("CREATED").build();

        when(orderService.create(any())).thenReturn(response);

        mockMvc.perform(post("/api/v2/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "customerId": 1,
                        "items": [{"sku": "SKU-001", "quantity": 2}]
                    }
                    """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderCode").value("ORD-001"));
    }

    @Test
    void createOrder_invalidRequest_returns400() throws Exception {
        mockMvc.perform(post("/api/v2/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "customerId": null, "items": [] }
                    """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }
}
```

---

## 4. Testing Patterns

### Given-When-Then (BDD Style)

```java
@Test
void givenActiveSubscription_whenCancelled_thenStatusIsCancelled() {
    // Given
    Subscription sub = createActiveSubscription();

    // When
    subscriptionService.cancel(sub.getId());

    // Then
    Subscription result = subscriptionRepo.findById(sub.getId()).orElseThrow();
    assertThat(result.getStatus()).isEqualTo(SubscriptionStatus.CANCELLED);
    assertThat(result.getCancelledAt()).isNotNull();
}
```

### Parameterized Tests

```java
@ParameterizedTest
@CsvSource({
    "CREATED,    CONFIRMED,  true",
    "CONFIRMED,  PROCESSING, true",
    "PROCESSING, SHIPPED,    true",
    "SHIPPED,    DELIVERED,  true",
    "CREATED,    DELIVERED,  false",   // Invalid: skip states
    "DELIVERED,  CREATED,    false",   // Invalid: backward
    "CANCELLED,  CONFIRMED,  false"    // Invalid: from terminal
})
void orderStatusTransition(String from, String to, boolean valid) {
    OrderStatus fromStatus = OrderStatus.valueOf(from);
    OrderStatus toStatus = OrderStatus.valueOf(to);

    assertThat(fromStatus.canTransitionTo(toStatus)).isEqualTo(valid);
}
```

### Testing Idempotency

```java
@Test
void processPayment_duplicateKey_returnsSameResult() {
    String idempotencyKey = "pay-" + UUID.randomUUID();
    PaymentRequest request = createPaymentRequest();

    // First call
    PaymentResult result1 = paymentService.process(idempotencyKey, request);
    assertThat(result1.getStatus()).isEqualTo("SUCCESS");

    // Second call with SAME key
    PaymentResult result2 = paymentService.process(idempotencyKey, request);

    // Must return same result, NOT process again
    assertThat(result2.getTransactionId()).isEqualTo(result1.getTransactionId());

    // Verify payment gateway called only ONCE
    verify(paymentGateway, times(1)).charge(any());
}
```

### Testing Concurrent Access

```java
@Test
void debitAccount_concurrentRequests_onlyOneSucceeds() throws Exception {
    Long accountId = createAccountWithBalance(new BigDecimal("100.00"));

    int threads = 10;
    BigDecimal debitAmount = new BigDecimal("100.00"); // Each tries to debit full balance
    ExecutorService executor = Executors.newFixedThreadPool(threads);
    CountDownLatch latch = new CountDownLatch(threads);
    AtomicInteger successCount = new AtomicInteger(0);
    AtomicInteger failCount = new AtomicInteger(0);

    for (int i = 0; i < threads; i++) {
        executor.submit(() -> {
            try {
                accountService.debit(accountId, debitAmount);
                successCount.incrementAndGet();
            } catch (InsufficientBalanceException e) {
                failCount.incrementAndGet();
            } finally {
                latch.countDown();
            }
        });
    }

    latch.await(10, TimeUnit.SECONDS);

    // Only ONE should succeed, rest should fail
    assertThat(successCount.get()).isEqualTo(1);
    assertThat(failCount.get()).isEqualTo(threads - 1);

    // Final balance should be 0
    Account account = accountRepo.findById(accountId).orElseThrow();
    assertThat(account.getBalance().compareTo(BigDecimal.ZERO)).isZero();
}
```

---

## 5. Không cần test gì

```
❌ Getter/Setter (Lombok generates)
❌ Spring framework code (already tested)
❌ Simple delegations (A calls B, that's it)
❌ Private methods (test via public API)
❌ Configuration classes (test at integration level)
❌ DTOs (test via API tests)
```

---

## 6. Test Coverage Guide

| Layer | Target | What to Test |
|-------|--------|-------------|
| Service | 80%+ | Business logic, edge cases, error paths |
| Repository | Integration | Complex queries, constraints |
| Controller | 70%+ | Input validation, status codes, error responses |
| Utils | 90%+ | Pure functions, boundary cases |
| Config | Skip | Test at integration level |

---

## Cách trả lời: "How do you approach testing?"

> "Tôi follow testing pyramid: nhiều unit tests, ít integration, minimal E2E.
>
> Unit tests: Service layer focus, mock dependencies, test business logic + edge cases.
> Integration tests: Testcontainers cho real DB, MockMvc cho API tests.
> Đặc biệt trong fintech, tôi test: BigDecimal precision, idempotency, concurrent access, state machine transitions.
>
> Tôi KHÔNG test: getters/setters, framework code, simple delegations.
> Focus test code có business value, không chạy theo coverage number."

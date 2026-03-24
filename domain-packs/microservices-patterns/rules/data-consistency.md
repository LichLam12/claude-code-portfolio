# Data Consistency in Distributed Systems

Production patterns for maintaining data consistency across microservices, with practical Java implementations.

---

## 1. CAP Theorem Explained Simply

### What It Is
In a distributed system, you can only guarantee TWO of these three properties:

- **C (Consistency)**: Every read receives the most recent write
- **A (Availability)**: Every request receives a response (not an error)
- **P (Partition Tolerance)**: System continues operating despite network failures

### The Reality
Network partitions WILL happen. So you must choose between:
- **CP**: Consistent + Partition Tolerant (sacrifice availability during partitions)
- **AP**: Available + Partition Tolerant (sacrifice consistency during partitions)

### Practical Examples

| System | Choice | Behavior |
|--------|--------|----------|
| PostgreSQL (single node) | CA | Consistent & available, but no partition tolerance |
| MongoDB (replica set) | CP | Rejects writes if majority not reachable |
| Cassandra | AP | Always accepts writes, eventual consistency |
| DynamoDB | Configurable | Strong or eventual consistency per request |

### Interview Quick Reference
> **Q: How does CAP theorem affect microservices design?**
> A: In microservices, we assume partitions will happen (services go down, networks fail). Most business applications choose AP for availability, accepting eventual consistency. For critical data (payments, inventory), we use patterns like Saga to maintain consistency across services.

> **Q: Is CAP theorem still relevant?**
> A: Yes, but it's been refined. PACELC extends it: during Partition, choose A or C; Else (no partition), choose Latency or Consistency. Most systems make different tradeoffs for different operations.

---

## 2. Eventual Consistency Patterns

### What It Is
Data will become consistent across all nodes eventually, but reads may return stale data temporarily.

### Pattern: Read Your Own Writes
Ensures a user sees their own updates immediately.

```java
@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderCacheService cacheService;

    @Transactional
    public Order createOrder(CreateOrderRequest request) {
        Order order = Order.create(request);
        Order savedOrder = orderRepository.save(order);

        // Write to cache for immediate read consistency
        cacheService.put(savedOrder.getId(), savedOrder);

        return savedOrder;
    }

    public Order getOrder(Long orderId, Long userId) {
        // First check cache (for read-your-writes consistency)
        Order cached = cacheService.get(orderId);
        if (cached != null && cached.getUserId().equals(userId)) {
            return cached;
        }

        // Fall back to database
        return orderRepository.findById(orderId)
            .orElseThrow(() -> new OrderNotFoundException(orderId));
    }
}
```

### Pattern: Monotonic Reads
Ensures a user never sees older data after seeing newer data.

```java
@Service
public class MonotonicReadService {

    private final ReadReplicaRouter replicaRouter;

    // Track last read position per user session
    private final Map<String, Long> sessionVersions = new ConcurrentHashMap<>();

    public Order getOrder(Long orderId, String sessionId) {
        Long minVersion = sessionVersions.get(sessionId);

        // Route to replica that has at least this version
        DataSource replica = replicaRouter.getReplicaWithVersion(minVersion);

        Order order = fetchFromReplica(replica, orderId);

        // Update session's minimum version
        sessionVersions.put(sessionId, order.getVersion());

        return order;
    }
}
```

### Pattern: Conflict-Free Replicated Data Types (CRDTs)
Data structures that can be updated independently and merged without conflicts.

```java
// G-Counter (Grow-only counter) - simple CRDT
public class GCounter {

    private final Map<String, Long> counts = new ConcurrentHashMap<>();
    private final String nodeId;

    public GCounter(String nodeId) {
        this.nodeId = nodeId;
    }

    public void increment() {
        counts.merge(nodeId, 1L, Long::sum);
    }

    public long value() {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    // Merge with another node's counter - always converges
    public void merge(GCounter other) {
        other.counts.forEach((node, count) ->
            counts.merge(node, count, Math::max)
        );
    }
}

// LWW-Register (Last-Writer-Wins) - for single values
@Data
public class LWWRegister<T> {

    private T value;
    private Instant timestamp;
    private String nodeId;

    public void set(T newValue, String nodeId) {
        Instant now = Instant.now();
        if (timestamp == null || now.isAfter(timestamp)) {
            this.value = newValue;
            this.timestamp = now;
            this.nodeId = nodeId;
        }
    }

    public void merge(LWWRegister<T> other) {
        if (other.timestamp.isAfter(this.timestamp)) {
            this.value = other.value;
            this.timestamp = other.timestamp;
            this.nodeId = other.nodeId;
        }
    }
}
```

---

## 3. Saga Pattern (Orchestration vs Choreography)

### What It Is
A sequence of local transactions where each step publishes events or commands that trigger the next step. If one step fails, compensating transactions undo the previous steps.

### Orchestration (Centralized Coordinator)

The Saga Orchestrator controls the flow and knows all the steps.

```java
// Saga Step Definition
@Data
@Builder
public class SagaStep<T> {
    private String name;
    private Function<SagaContext, T> action;
    private Consumer<SagaContext> compensation;
}

// Saga Context
@Data
public class SagaContext {
    private Long orderId;
    private Long customerId;
    private BigDecimal amount;
    private Map<String, Object> data = new HashMap<>();
    private List<String> completedSteps = new ArrayList<>();
}

// Saga Orchestrator
@Service
@Slf4j
public class OrderSagaOrchestrator {

    private final InventoryService inventoryService;
    private final PaymentService paymentService;
    private final ShippingService shippingService;
    private final NotificationService notificationService;
    private final SagaStateRepository sagaStateRepository;

    @Transactional
    public SagaResult executeOrderSaga(CreateOrderCommand command) {
        SagaContext context = new SagaContext();
        context.setOrderId(command.getOrderId());
        context.setCustomerId(command.getCustomerId());
        context.setAmount(command.getTotalAmount());

        List<SagaStep<?>> steps = buildSagaSteps();
        List<SagaStep<?>> completedSteps = new ArrayList<>();

        try {
            for (SagaStep<?> step : steps) {
                log.info("Executing saga step: {} for order: {}",
                        step.getName(), context.getOrderId());

                // Execute step
                Object result = step.getAction().apply(context);
                context.getData().put(step.getName() + "_result", result);
                context.getCompletedSteps().add(step.getName());
                completedSteps.add(step);

                // Persist saga state
                saveSagaState(context, step.getName(), SagaStepStatus.COMPLETED);
            }

            return SagaResult.success(context.getOrderId());

        } catch (Exception e) {
            log.error("Saga failed at step for order: {}", context.getOrderId(), e);

            // Execute compensations in reverse order
            compensate(completedSteps, context);

            return SagaResult.failed(context.getOrderId(), e.getMessage());
        }
    }

    private List<SagaStep<?>> buildSagaSteps() {
        return List.of(
            SagaStep.<ReservationResult>builder()
                .name("reserve_inventory")
                .action(ctx -> inventoryService.reserve(
                    ctx.getOrderId(),
                    (List<OrderItem>) ctx.getData().get("items")))
                .compensation(ctx -> inventoryService.releaseReservation(ctx.getOrderId()))
                .build(),

            SagaStep.<PaymentResult>builder()
                .name("process_payment")
                .action(ctx -> paymentService.charge(
                    ctx.getCustomerId(),
                    ctx.getAmount()))
                .compensation(ctx -> {
                    PaymentResult paymentResult = (PaymentResult)
                        ctx.getData().get("process_payment_result");
                    paymentService.refund(paymentResult.getTransactionId());
                })
                .build(),

            SagaStep.<ShippingResult>builder()
                .name("create_shipment")
                .action(ctx -> shippingService.createShipment(ctx.getOrderId()))
                .compensation(ctx -> shippingService.cancelShipment(ctx.getOrderId()))
                .build(),

            SagaStep.<Void>builder()
                .name("send_notification")
                .action(ctx -> {
                    notificationService.sendOrderConfirmation(ctx.getOrderId());
                    return null;
                })
                .compensation(ctx -> { /* Notifications don't need compensation */ })
                .build()
        );
    }

    private void compensate(List<SagaStep<?>> completedSteps, SagaContext context) {
        // Reverse order for compensation
        Collections.reverse(completedSteps);

        for (SagaStep<?> step : completedSteps) {
            try {
                log.info("Compensating step: {} for order: {}",
                        step.getName(), context.getOrderId());
                step.getCompensation().accept(context);
                saveSagaState(context, step.getName(), SagaStepStatus.COMPENSATED);
            } catch (Exception e) {
                log.error("Compensation failed for step: {}", step.getName(), e);
                // Mark for manual intervention
                saveSagaState(context, step.getName(), SagaStepStatus.COMPENSATION_FAILED);
            }
        }
    }
}
```

**Saga State Persistence:**
```java
@Entity
@Table(name = "saga_state")
@Data
public class SagaState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String sagaId;

    @Column(nullable = false)
    private String sagaType;

    @Column(nullable = false)
    private Long aggregateId;

    @Column(nullable = false)
    private String currentStep;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private SagaStatus status;

    @Column(columnDefinition = "JSON")
    private String context;

    private Instant createdAt;
    private Instant updatedAt;
}

public enum SagaStatus {
    STARTED, IN_PROGRESS, COMPLETED, COMPENSATING, COMPENSATED, FAILED
}
```

### Choreography (Decentralized, Event-Based)

Each service listens for events and decides its own actions.

```java
// Order Service - publishes OrderCreated event
@Service
@Transactional
public class OrderService {

    private final OrderRepository orderRepository;
    private final EventPublisher eventPublisher;

    public Order createOrder(CreateOrderRequest request) {
        Order order = Order.create(request);
        order.setStatus(OrderStatus.PENDING);
        Order savedOrder = orderRepository.save(order);

        // Publish event - other services will react
        eventPublisher.publish(new OrderCreatedEvent(
            savedOrder.getId(),
            savedOrder.getCustomerId(),
            savedOrder.getItems(),
            savedOrder.getTotalAmount()
        ));

        return savedOrder;
    }

    // React to downstream events
    @EventListener
    public void onInventoryReserved(InventoryReservedEvent event) {
        orderRepository.findById(event.getOrderId())
            .ifPresent(order -> {
                order.setStatus(OrderStatus.INVENTORY_RESERVED);
                orderRepository.save(order);
            });
    }

    @EventListener
    public void onInventoryReservationFailed(InventoryReservationFailedEvent event) {
        orderRepository.findById(event.getOrderId())
            .ifPresent(order -> {
                order.setStatus(OrderStatus.FAILED);
                order.setFailureReason(event.getReason());
                orderRepository.save(order);
            });
    }
}

// Inventory Service - reacts to OrderCreated
@Component
@Slf4j
public class InventoryEventHandler {

    private final InventoryService inventoryService;
    private final EventPublisher eventPublisher;

    @KafkaListener(topics = "order-events", groupId = "inventory-service")
    public void handleOrderCreated(OrderCreatedEvent event) {
        log.info("Received OrderCreated for order: {}", event.getOrderId());

        try {
            ReservationResult result = inventoryService.reserve(
                event.getOrderId(),
                event.getItems()
            );

            eventPublisher.publish(new InventoryReservedEvent(
                event.getOrderId(),
                result.getReservationId()
            ));

        } catch (InsufficientInventoryException e) {
            eventPublisher.publish(new InventoryReservationFailedEvent(
                event.getOrderId(),
                e.getMessage()
            ));
        }
    }

    @KafkaListener(topics = "payment-events", groupId = "inventory-service")
    public void handlePaymentFailed(PaymentFailedEvent event) {
        // Compensate: release reservation
        log.info("Payment failed, releasing inventory for order: {}",
                event.getOrderId());
        inventoryService.releaseReservation(event.getOrderId());
    }
}

// Payment Service - reacts to InventoryReserved
@Component
@Slf4j
public class PaymentEventHandler {

    private final PaymentService paymentService;
    private final EventPublisher eventPublisher;

    @KafkaListener(topics = "inventory-events", groupId = "payment-service")
    public void handleInventoryReserved(InventoryReservedEvent event) {
        log.info("Inventory reserved, processing payment for order: {}",
                event.getOrderId());

        try {
            PaymentResult result = paymentService.charge(event.getOrderId());

            eventPublisher.publish(new PaymentCompletedEvent(
                event.getOrderId(),
                result.getTransactionId()
            ));

        } catch (PaymentException e) {
            eventPublisher.publish(new PaymentFailedEvent(
                event.getOrderId(),
                e.getMessage()
            ));
        }
    }
}
```

### Orchestration vs Choreography Comparison

| Aspect | Orchestration | Choreography |
|--------|---------------|--------------|
| **Coupling** | Services coupled to orchestrator | Services independent |
| **Visibility** | Single place to see flow | Flow spread across services |
| **Complexity** | Simpler to understand | Harder to trace |
| **Failure handling** | Centralized | Distributed |
| **Scalability** | Orchestrator can be bottleneck | Scales independently |
| **Use when** | Complex flows, many steps | Simple flows, loose coupling |

### Interview Quick Reference
> **Q: When would you choose orchestration over choreography?**
> A: Orchestration when: complex business flows with many steps, need clear visibility into saga state, compensations are complex. Choreography when: services are truly independent, simple 2-3 step flows, want maximum decoupling.

> **Q: How do you handle saga failures?**
> A: Track saga state persistently. Execute compensating transactions in reverse order. For unrecoverable failures, mark for manual intervention. Use timeouts to detect hung sagas.

---

## 4. Two-Phase Commit (2PC) - Why NOT to Use

### What It Is
A distributed transaction protocol where a coordinator asks all participants to prepare, then commit (or abort).

### Why It Fails in Microservices

```java
// ANTI-PATTERN: Distributed transaction across services
@Transactional(propagation = Propagation.REQUIRED)
public void createOrderWithDistributedTransaction(CreateOrderRequest request) {
    // This DOESN'T work across microservices!

    // Step 1: Create order in Order Service DB
    orderRepository.save(order);

    // Step 2: Reserve inventory in Inventory Service DB
    // This is a DIFFERENT database - transaction doesn't span!
    inventoryClient.reserve(order.getId(), order.getItems());

    // Step 3: Process payment in Payment Service DB
    paymentClient.charge(order.getId(), order.getAmount());

    // If payment fails, order is already committed!
}
```

### Problems with 2PC

1. **Blocking**: All participants hold locks waiting for coordinator
2. **Single point of failure**: Coordinator failure leaves participants uncertain
3. **Latency**: Multiple round trips increase response time
4. **Not supported**: Most microservices don't support XA transactions
5. **Availability**: Any participant being down blocks the whole transaction

### What to Use Instead

```java
// CORRECT: Use Saga pattern with eventual consistency
@Service
public class OrderService {

    @Transactional // Local transaction only
    public Order createOrder(CreateOrderRequest request) {
        Order order = Order.create(request);
        order.setStatus(OrderStatus.PENDING);
        Order savedOrder = orderRepository.save(order);

        // Write to outbox - same transaction
        outboxRepository.save(OutboxEvent.builder()
            .aggregateType("Order")
            .aggregateId(savedOrder.getId().toString())
            .eventType("OrderCreated")
            .payload(toJson(OrderCreatedEvent.from(savedOrder)))
            .build());

        return savedOrder;
    }
}
```

---

## 5. Change Data Capture (CDC) with Debezium

### What It Is
Captures database changes (inserts, updates, deletes) from the transaction log and streams them as events.

### When to Use
- Sync data between services without coupling
- Build read models from write models
- Replicate data to analytics systems
- Implement event sourcing without changing application code

### Debezium Configuration

**Docker Compose Setup:**
```yaml
version: '3'
services:
  zookeeper:
    image: confluentinc/cp-zookeeper:7.3.0
    environment:
      ZOOKEEPER_CLIENT_PORT: 2181

  kafka:
    image: confluentinc/cp-kafka:7.3.0
    depends_on:
      - zookeeper
    environment:
      KAFKA_BROKER_ID: 1
      KAFKA_ZOOKEEPER_CONNECT: zookeeper:2181
      KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://kafka:9092

  debezium:
    image: debezium/connect:2.3
    depends_on:
      - kafka
    environment:
      BOOTSTRAP_SERVERS: kafka:9092
      GROUP_ID: debezium-cluster
      CONFIG_STORAGE_TOPIC: debezium_configs
      OFFSET_STORAGE_TOPIC: debezium_offsets
      STATUS_STORAGE_TOPIC: debezium_status
```

**MySQL Connector Configuration:**
```json
{
  "name": "order-connector",
  "config": {
    "connector.class": "io.debezium.connector.mysql.MySqlConnector",
    "database.hostname": "mysql",
    "database.port": "3306",
    "database.user": "debezium",
    "database.password": "dbz",
    "database.server.id": "1",
    "database.server.name": "order-db",
    "database.include.list": "orders",
    "table.include.list": "orders.orders,orders.order_items",
    "database.history.kafka.bootstrap.servers": "kafka:9092",
    "database.history.kafka.topic": "schema-changes.orders",
    "include.schema.changes": "true",
    "transforms": "unwrap",
    "transforms.unwrap.type": "io.debezium.transforms.ExtractNewRecordState",
    "transforms.unwrap.drop.tombstones": "false",
    "key.converter": "org.apache.kafka.connect.json.JsonConverter",
    "value.converter": "org.apache.kafka.connect.json.JsonConverter"
  }
}
```

**CDC Event Consumer:**
```java
@Component
@Slf4j
public class OrderCdcConsumer {

    private final AnalyticsService analyticsService;
    private final SearchIndexService searchIndexService;

    @KafkaListener(topics = "order-db.orders.orders")
    public void handleOrderChange(
            @Payload String payload,
            @Header("__op") String operation) {

        CdcEvent event = parseEvent(payload);

        switch (operation) {
            case "c": // Create
                log.info("Order created: {}", event.getAfter().get("id"));
                searchIndexService.indexOrder(event.getAfter());
                analyticsService.trackOrderCreated(event.getAfter());
                break;

            case "u": // Update
                log.info("Order updated: {}", event.getAfter().get("id"));
                searchIndexService.updateOrder(event.getAfter());

                // Detect status changes
                String oldStatus = (String) event.getBefore().get("status");
                String newStatus = (String) event.getAfter().get("status");
                if (!oldStatus.equals(newStatus)) {
                    analyticsService.trackStatusChange(
                        event.getAfter().get("id"),
                        oldStatus,
                        newStatus
                    );
                }
                break;

            case "d": // Delete
                log.info("Order deleted: {}", event.getBefore().get("id"));
                searchIndexService.deleteOrder(event.getBefore().get("id"));
                break;
        }
    }

    @Data
    static class CdcEvent {
        private Map<String, Object> before;
        private Map<String, Object> after;
        private Source source;
        private String op;
        private Long tsMs;
    }
}
```

### Anti-Patterns to Avoid
- **Relying on CDC for synchronous operations**: CDC is eventually consistent
- **Not handling duplicates**: CDC can replay events; make consumers idempotent
- **Large payloads**: Only capture necessary columns

---

## 6. Distributed Locks (Redis-Based)

### What It Is
A mechanism to ensure only one process can execute a critical section across multiple service instances.

### When to Use
- Prevent duplicate processing of the same resource
- Coordinate exclusive access to external resources
- Implement leader election

### Redisson Implementation

```java
@Configuration
public class RedissonConfig {

    @Value("${spring.redis.host}")
    private String redisHost;

    @Value("${spring.redis.port}")
    private int redisPort;

    @Bean
    public RedissonClient redissonClient() {
        Config config = new Config();
        config.useSingleServer()
            .setAddress("redis://" + redisHost + ":" + redisPort)
            .setConnectionPoolSize(10)
            .setConnectionMinimumIdleSize(5);
        return Redisson.create(config);
    }
}

@Service
@Slf4j
public class DistributedLockService {

    private final RedissonClient redissonClient;

    public DistributedLockService(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    /**
     * Execute action with distributed lock.
     *
     * @param lockKey Unique key for the lock
     * @param waitTime Max time to wait for lock acquisition
     * @param leaseTime Max time to hold lock (auto-release)
     * @param action Action to execute while holding lock
     */
    public <T> T executeWithLock(String lockKey,
                                  Duration waitTime,
                                  Duration leaseTime,
                                  Supplier<T> action) {
        RLock lock = redissonClient.getLock(lockKey);
        boolean acquired = false;

        try {
            acquired = lock.tryLock(
                waitTime.toMillis(),
                leaseTime.toMillis(),
                TimeUnit.MILLISECONDS
            );

            if (!acquired) {
                throw new LockAcquisitionException(
                    "Could not acquire lock: " + lockKey);
            }

            log.debug("Lock acquired: {}", lockKey);
            return action.get();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LockAcquisitionException("Lock acquisition interrupted", e);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("Lock released: {}", lockKey);
            }
        }
    }

    /**
     * Try to execute action, return empty if lock not available.
     */
    public <T> Optional<T> tryExecuteWithLock(String lockKey,
                                               Duration leaseTime,
                                               Supplier<T> action) {
        RLock lock = redissonClient.getLock(lockKey);

        if (lock.tryLock()) {
            try {
                return Optional.of(action.get());
            } finally {
                lock.unlock();
            }
        }
        return Optional.empty();
    }
}

// Usage in service
@Service
public class PaymentProcessingService {

    private final DistributedLockService lockService;
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;

    public PaymentResult processPayment(Long orderId, BigDecimal amount) {
        String lockKey = "payment:order:" + orderId;

        return lockService.executeWithLock(
            lockKey,
            Duration.ofSeconds(5),   // Wait up to 5 seconds
            Duration.ofSeconds(30),  // Lock expires after 30 seconds
            () -> {
                // Check if already processed (idempotency)
                Optional<Payment> existing = paymentRepository
                    .findByOrderId(orderId);
                if (existing.isPresent()) {
                    return PaymentResult.alreadyProcessed(
                        existing.get().getTransactionId());
                }

                // Process payment
                PaymentResult result = paymentGateway.charge(orderId, amount);

                // Save result
                paymentRepository.save(Payment.builder()
                    .orderId(orderId)
                    .transactionId(result.getTransactionId())
                    .amount(amount)
                    .status(result.getStatus())
                    .build());

                return result;
            }
        );
    }
}
```

**Fair Lock (FIFO ordering):**
```java
public <T> T executeWithFairLock(String lockKey, Supplier<T> action) {
    RLock lock = redissonClient.getFairLock(lockKey);
    lock.lock();
    try {
        return action.get();
    } finally {
        lock.unlock();
    }
}
```

**Read-Write Lock:**
```java
public <T> T executeWithReadLock(String lockKey, Supplier<T> action) {
    RReadWriteLock rwLock = redissonClient.getReadWriteLock(lockKey);
    RLock readLock = rwLock.readLock();
    readLock.lock();
    try {
        return action.get();
    } finally {
        readLock.unlock();
    }
}

public <T> T executeWithWriteLock(String lockKey, Supplier<T> action) {
    RReadWriteLock rwLock = redissonClient.getReadWriteLock(lockKey);
    RLock writeLock = rwLock.writeLock();
    writeLock.lock();
    try {
        return action.get();
    } finally {
        writeLock.unlock();
    }
}
```

### Anti-Patterns to Avoid
- **No timeout/lease time**: Lock held forever if process crashes
- **Lock key too broad**: "payment-lock" vs "payment:order:123"
- **Holding lock during I/O**: Keep critical section minimal
- **Not handling lock failure**: Always have fallback behavior

### Interview Quick Reference
> **Q: How do you prevent deadlocks with distributed locks?**
> A: Always use lease times (auto-expiry), acquire locks in consistent order, use timeouts on lock acquisition, and implement circuit breakers for lock failures.

---

## 7. Idempotent Consumer Pattern

### What It Is
Ensures processing a message multiple times produces the same result as processing it once.

### When to Use
- ALWAYS for event consumers (messages can be delivered multiple times)
- API endpoints that may be retried
- Any operation where duplicates are possible

### Implementation

```java
@Entity
@Table(name = "processed_events")
@Data
public class ProcessedEvent {

    @Id
    private String eventId;

    @Column(nullable = false)
    private String eventType;

    @Column(nullable = false)
    private Instant processedAt;

    @Column(columnDefinition = "JSON")
    private String result;
}

@Repository
public interface ProcessedEventRepository
    extends JpaRepository<ProcessedEvent, String> {

    boolean existsByEventId(String eventId);
}

@Service
@Slf4j
public class IdempotentEventProcessor {

    private final ProcessedEventRepository processedEventRepository;

    /**
     * Process event idempotently.
     *
     * @param eventId Unique event identifier
     * @param eventType Event type for logging
     * @param processor The actual processing logic
     * @return Result (either new or cached from previous processing)
     */
    @Transactional
    public <T> T processIdempotently(String eventId,
                                      String eventType,
                                      Supplier<T> processor) {
        // Check if already processed
        Optional<ProcessedEvent> existing = processedEventRepository
            .findById(eventId);

        if (existing.isPresent()) {
            log.info("Event {} already processed, returning cached result",
                    eventId);
            return deserializeResult(existing.get().getResult());
        }

        // Process event
        T result = processor.get();

        // Record as processed
        ProcessedEvent record = new ProcessedEvent();
        record.setEventId(eventId);
        record.setEventType(eventType);
        record.setProcessedAt(Instant.now());
        record.setResult(serializeResult(result));
        processedEventRepository.save(record);

        log.info("Event {} processed successfully", eventId);
        return result;
    }
}

// Usage in Kafka consumer
@Component
public class OrderEventConsumer {

    private final IdempotentEventProcessor idempotentProcessor;
    private final OrderService orderService;

    @KafkaListener(topics = "payment-events")
    public void handlePaymentCompleted(
            @Payload PaymentCompletedEvent event,
            Acknowledgment ack) {

        idempotentProcessor.processIdempotently(
            event.getEventId(),
            "PaymentCompleted",
            () -> {
                orderService.markOrderPaid(
                    event.getOrderId(),
                    event.getTransactionId()
                );
                return null;
            }
        );

        ack.acknowledge();
    }
}
```

**Idempotency Key in REST APIs:**
```java
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;
    private final IdempotencyService idempotencyService;

    @PostMapping
    public ResponseEntity<PaymentResponse> createPayment(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PaymentRequest request) {

        // Check for existing result
        Optional<PaymentResponse> cached = idempotencyService
            .getCachedResponse(idempotencyKey, PaymentResponse.class);

        if (cached.isPresent()) {
            return ResponseEntity.ok(cached.get());
        }

        // Process payment
        PaymentResponse response = paymentService.processPayment(request);

        // Cache result
        idempotencyService.cacheResponse(idempotencyKey, response,
            Duration.ofHours(24));

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}

@Service
public class IdempotencyService {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public <T> Optional<T> getCachedResponse(String key, Class<T> type) {
        String cached = redisTemplate.opsForValue()
            .get("idempotency:" + key);

        if (cached == null) {
            return Optional.empty();
        }

        return Optional.of(objectMapper.readValue(cached, type));
    }

    public void cacheResponse(String key, Object response, Duration ttl) {
        String value = objectMapper.writeValueAsString(response);
        redisTemplate.opsForValue()
            .set("idempotency:" + key, value, ttl);
    }
}
```

### Anti-Patterns to Avoid
- **Idempotency key too specific**: Should identify the logical operation
- **No TTL on idempotency records**: Table/cache grows forever
- **Checking after processing**: Check BEFORE to avoid side effects

---

## 8. Transactional Outbox Pattern (Detailed)

### What It Is
Writes events to an outbox table in the same transaction as business data, then a separate process publishes to message broker.

### Complete Implementation

**Outbox Entity:**
```java
@Entity
@Table(name = "outbox_events", indexes = {
    @Index(name = "idx_outbox_status_created", columnList = "status, created_at")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String aggregateType;

    @Column(nullable = false, length = 100)
    private String aggregateId;

    @Column(nullable = false, length = 100)
    private String eventType;

    @Column(columnDefinition = "JSON", nullable = false)
    private String payload;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private OutboxStatus status;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant processedAt;

    @Column(nullable = false)
    private Integer retryCount;

    @Column(length = 1000)
    private String lastError;

    @Version
    private Long version;
}

public enum OutboxStatus {
    PENDING,
    PROCESSING,
    SENT,
    FAILED
}
```

**Outbox Service:**
```java
@Service
@Transactional
@Slf4j
public class OutboxService {

    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    /**
     * Write event to outbox - called within business transaction.
     */
    public void writeEvent(String aggregateType,
                           String aggregateId,
                           String eventType,
                           Object event) {
        try {
            OutboxEvent outboxEvent = OutboxEvent.builder()
                .aggregateType(aggregateType)
                .aggregateId(aggregateId)
                .eventType(eventType)
                .payload(objectMapper.writeValueAsString(event))
                .status(OutboxStatus.PENDING)
                .createdAt(Instant.now())
                .retryCount(0)
                .build();

            outboxRepository.save(outboxEvent);
            log.debug("Outbox event written: {} for {}:{}",
                     eventType, aggregateType, aggregateId);

        } catch (JsonProcessingException e) {
            throw new OutboxException("Failed to serialize event", e);
        }
    }
}

// Usage in business service
@Service
@Transactional
public class OrderService {

    private final OrderRepository orderRepository;
    private final OutboxService outboxService;

    public Order createOrder(CreateOrderRequest request) {
        // Business logic
        Order order = Order.create(request);
        Order savedOrder = orderRepository.save(order);

        // Write to outbox in same transaction
        outboxService.writeEvent(
            "Order",
            savedOrder.getId().toString(),
            "OrderCreated",
            OrderCreatedEvent.from(savedOrder)
        );

        return savedOrder;
        // Transaction commits: both order AND outbox event are persisted atomically
    }
}
```

**Outbox Processor (Publisher):**
```java
@Component
@Slf4j
public class OutboxProcessor {

    private final OutboxEventRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TopicResolver topicResolver;

    private static final int BATCH_SIZE = 100;
    private static final int MAX_RETRIES = 5;

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void processOutbox() {
        List<OutboxEvent> events = outboxRepository
            .findByStatusAndRetryCountLessThanOrderByCreatedAtAsc(
                OutboxStatus.PENDING,
                MAX_RETRIES,
                PageRequest.of(0, BATCH_SIZE)
            );

        if (events.isEmpty()) {
            return;
        }

        log.info("Processing {} outbox events", events.size());

        for (OutboxEvent event : events) {
            processEvent(event);
        }
    }

    private void processEvent(OutboxEvent event) {
        try {
            // Mark as processing (optimistic lock prevents duplicates)
            event.setStatus(OutboxStatus.PROCESSING);
            outboxRepository.save(event);

            // Determine topic
            String topic = topicResolver.resolveTopicFor(event.getAggregateType());

            // Send to Kafka
            ProducerRecord<String, String> record = new ProducerRecord<>(
                topic,
                null,
                event.getCreatedAt().toEpochMilli(),
                event.getAggregateId(),
                event.getPayload(),
                createHeaders(event)
            );

            kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);

            // Mark as sent
            event.setStatus(OutboxStatus.SENT);
            event.setProcessedAt(Instant.now());
            outboxRepository.save(event);

            log.debug("Published outbox event: {} to topic: {}",
                     event.getId(), topic);

        } catch (OptimisticLockingFailureException e) {
            // Another instance is processing this event
            log.debug("Event {} being processed by another instance", event.getId());

        } catch (Exception e) {
            log.error("Failed to publish outbox event: {}", event.getId(), e);
            handleFailure(event, e);
        }
    }

    private void handleFailure(OutboxEvent event, Exception e) {
        event.setStatus(OutboxStatus.PENDING);
        event.setRetryCount(event.getRetryCount() + 1);
        event.setLastError(e.getMessage());

        if (event.getRetryCount() >= MAX_RETRIES) {
            event.setStatus(OutboxStatus.FAILED);
            // Alert for manual intervention
            alertService.sendOutboxFailureAlert(event);
        }

        outboxRepository.save(event);
    }

    private Iterable<Header> createHeaders(OutboxEvent event) {
        return List.of(
            new RecordHeader("eventType", event.getEventType().getBytes()),
            new RecordHeader("aggregateType", event.getAggregateType().getBytes()),
            new RecordHeader("eventId", String.valueOf(event.getId()).getBytes())
        );
    }
}
```

**Outbox Cleanup Job:**
```java
@Component
@Slf4j
public class OutboxCleanupJob {

    private final OutboxEventRepository outboxRepository;

    @Scheduled(cron = "0 0 3 * * *") // Run at 3 AM daily
    @Transactional
    public void cleanupOldEvents() {
        Instant cutoff = Instant.now().minus(7, ChronoUnit.DAYS);

        int deleted = outboxRepository.deleteByStatusAndProcessedAtBefore(
            OutboxStatus.SENT, cutoff);

        log.info("Cleaned up {} old outbox events", deleted);
    }
}
```

---

## 9. Event Ordering Guarantees

### What It Is
Ensuring events for the same entity are processed in the order they occurred.

### Kafka Partition-Based Ordering

```java
@Service
@Slf4j
public class OrderedEventPublisher {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    /**
     * Publish event with ordering guarantee.
     * Events with same partition key go to same partition = ordered processing.
     */
    public void publishOrderEvent(OrderEvent event) {
        // Use order ID as key - all events for same order go to same partition
        String partitionKey = String.valueOf(event.getOrderId());

        kafkaTemplate.send("order-events", partitionKey, event)
            .whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish event for order: {}",
                             event.getOrderId(), ex);
                } else {
                    log.info("Published event for order: {} to partition: {}",
                            event.getOrderId(),
                            result.getRecordMetadata().partition());
                }
            });
    }
}
```

**Sequential Consumer Processing:**
```java
@Configuration
public class KafkaConsumerConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, Object>
            orderedKafkaListenerContainerFactory(
                ConsumerFactory<String, Object> consumerFactory) {

        ConcurrentKafkaListenerContainerFactory<String, Object> factory =
            new ConcurrentKafkaListenerContainerFactory<>();

        factory.setConsumerFactory(consumerFactory);
        // Single consumer per partition maintains order
        factory.setConcurrency(1);
        factory.getContainerProperties()
            .setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);

        return factory;
    }
}

@Component
public class OrderedEventConsumer {

    @KafkaListener(
        topics = "order-events",
        containerFactory = "orderedKafkaListenerContainerFactory"
    )
    public void handleOrderEvent(
            @Payload OrderEvent event,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset,
            Acknowledgment ack) {

        log.info("Processing event: {} from partition: {} offset: {}",
                event.getEventType(), partition, offset);

        // Process sequentially within partition
        processEvent(event);

        // Only ack after successful processing
        ack.acknowledge();
    }
}
```

**Sequence Number Validation:**
```java
@Service
public class SequencedEventProcessor {

    private final Map<Long, Long> lastProcessedSequence = new ConcurrentHashMap<>();

    public void processEvent(OrderEvent event) {
        Long orderId = event.getOrderId();
        Long eventSequence = event.getSequenceNumber();

        Long lastSequence = lastProcessedSequence.get(orderId);

        if (lastSequence != null && eventSequence <= lastSequence) {
            log.warn("Out-of-order event detected: order={} seq={} last={}",
                    orderId, eventSequence, lastSequence);
            // Handle: skip, buffer, or error
            return;
        }

        if (lastSequence != null && eventSequence > lastSequence + 1) {
            log.warn("Gap detected: order={} expected={} got={}",
                    orderId, lastSequence + 1, eventSequence);
            // Handle: buffer and wait, or request missing events
            bufferEvent(event);
            return;
        }

        // Process in order
        doProcess(event);
        lastProcessedSequence.put(orderId, eventSequence);
    }
}
```

---

## 10. Conflict Resolution Strategies

### What It Is
Handling situations where multiple services or nodes update the same data concurrently.

### Last-Writer-Wins (LWW)
Simple but may lose data.

```java
@Entity
public class Document {

    @Id
    private Long id;

    private String content;

    @Version
    private Instant lastModified;

    private String lastModifiedBy;

    public void update(String newContent, String modifiedBy, Instant timestamp) {
        if (timestamp.isAfter(this.lastModified)) {
            this.content = newContent;
            this.lastModified = timestamp;
            this.lastModifiedBy = modifiedBy;
        }
        // Else: ignore older update
    }
}
```

### Optimistic Locking with Retry
```java
@Service
@Slf4j
public class OptimisticLockingService {

    private final OrderRepository orderRepository;

    @Retryable(
        retryFor = OptimisticLockingFailureException.class,
        maxAttempts = 3,
        backoff = @Backoff(delay = 100, multiplier = 2)
    )
    @Transactional
    public Order updateOrderStatus(Long orderId, OrderStatus newStatus) {
        Order order = orderRepository.findById(orderId)
            .orElseThrow(() -> new OrderNotFoundException(orderId));

        order.setStatus(newStatus);

        return orderRepository.save(order);
        // If version mismatch, OptimisticLockingFailureException thrown
        // @Retryable will reload and retry
    }

    @Recover
    public Order recoverFromConflict(OptimisticLockingFailureException e,
                                      Long orderId,
                                      OrderStatus newStatus) {
        log.error("Failed to update order {} after retries", orderId);
        throw new ConflictException("Unable to update order due to concurrent modifications");
    }
}
```

### Merge Strategy
```java
public class OrderMergeStrategy {

    public Order merge(Order local, Order remote) {
        Order merged = new Order();
        merged.setId(local.getId());

        // For each field, decide how to merge

        // Status: prefer more "advanced" status
        merged.setStatus(mergeStatus(local.getStatus(), remote.getStatus()));

        // Amount: prefer higher value (business rule)
        merged.setTotalAmount(
            local.getTotalAmount().max(remote.getTotalAmount())
        );

        // Notes: concatenate
        merged.setNotes(mergeNotes(local.getNotes(), remote.getNotes()));

        // Timestamps: use latest
        merged.setUpdatedAt(
            local.getUpdatedAt().isAfter(remote.getUpdatedAt())
                ? local.getUpdatedAt()
                : remote.getUpdatedAt()
        );

        return merged;
    }

    private OrderStatus mergeStatus(OrderStatus local, OrderStatus remote) {
        // Define status precedence
        Map<OrderStatus, Integer> precedence = Map.of(
            OrderStatus.PENDING, 1,
            OrderStatus.CONFIRMED, 2,
            OrderStatus.SHIPPED, 3,
            OrderStatus.DELIVERED, 4,
            OrderStatus.CANCELLED, 5
        );

        return precedence.get(local) >= precedence.get(remote) ? local : remote;
    }
}
```

### Vector Clocks for Causality
```java
@Data
public class VectorClock {

    private Map<String, Long> clock = new ConcurrentHashMap<>();

    public void increment(String nodeId) {
        clock.merge(nodeId, 1L, Long::sum);
    }

    public void merge(VectorClock other) {
        other.clock.forEach((node, time) ->
            clock.merge(node, time, Math::max)
        );
    }

    public Comparison compareTo(VectorClock other) {
        boolean thisGreater = false;
        boolean otherGreater = false;

        Set<String> allNodes = new HashSet<>();
        allNodes.addAll(this.clock.keySet());
        allNodes.addAll(other.clock.keySet());

        for (String node : allNodes) {
            long thisTime = this.clock.getOrDefault(node, 0L);
            long otherTime = other.clock.getOrDefault(node, 0L);

            if (thisTime > otherTime) thisGreater = true;
            if (otherTime > thisTime) otherGreater = true;
        }

        if (thisGreater && otherGreater) return Comparison.CONCURRENT;
        if (thisGreater) return Comparison.AFTER;
        if (otherGreater) return Comparison.BEFORE;
        return Comparison.EQUAL;
    }

    public enum Comparison {
        BEFORE, AFTER, EQUAL, CONCURRENT
    }
}

// Usage
@Entity
public class Document {

    @Id
    private String id;

    private String content;

    @Convert(converter = VectorClockConverter.class)
    private VectorClock vectorClock;

    public UpdateResult applyUpdate(String newContent, VectorClock incomingClock) {
        VectorClock.Comparison comparison = this.vectorClock.compareTo(incomingClock);

        switch (comparison) {
            case BEFORE:
                // Incoming is newer, apply it
                this.content = newContent;
                this.vectorClock = incomingClock;
                return UpdateResult.APPLIED;

            case AFTER:
                // Local is newer, ignore incoming
                return UpdateResult.IGNORED;

            case CONCURRENT:
                // Conflict! Need resolution
                return UpdateResult.CONFLICT;

            case EQUAL:
                // Same version, no change needed
                return UpdateResult.NO_CHANGE;
        }
        return UpdateResult.UNKNOWN;
    }
}
```

---

## Interview Quick Reference Summary

| Topic | Key Point |
|-------|-----------|
| **CAP Theorem** | Choose AP for most microservices; CP for critical data |
| **Eventual Consistency** | Use read-your-writes, monotonic reads patterns |
| **Saga - Orchestration** | Central coordinator, easier to understand, good for complex flows |
| **Saga - Choreography** | Decentralized, loosely coupled, harder to trace |
| **2PC** | Don't use in microservices - blocking, single point of failure |
| **CDC** | Non-invasive way to capture changes; use for syncing/analytics |
| **Distributed Locks** | Always use lease times; prefer Redis/Redisson |
| **Idempotency** | Required for all consumers; use event ID + processed table |
| **Outbox Pattern** | Atomic write of data + event; separate publisher process |
| **Event Ordering** | Partition by entity ID; single consumer per partition |
| **Conflict Resolution** | LWW for simple, optimistic locking for most, vector clocks for complex |

### Common Interview Questions

> **Q: How do you ensure exactly-once processing in Kafka?**
> A: You can't truly achieve exactly-once in distributed systems. Instead, use "effectively once" via idempotent consumers: store processed event IDs, check before processing, use database transactions for atomicity.

> **Q: When would you choose Saga over distributed transactions?**
> A: Always in microservices. Distributed transactions (2PC) block resources, don't scale, and create tight coupling. Sagas provide eventual consistency with compensation, fitting the microservices model.

> **Q: How do you handle out-of-order events?**
> A: Use Kafka partitioning (same key = same partition = ordered). Add sequence numbers to events. Buffer out-of-order events and wait for missing ones. Or make operations commutative so order doesn't matter.

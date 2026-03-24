# Scalability & High Availability Patterns

Comprehensive guide to building systems that scale and remain available under load.

---

## 1. Horizontal vs Vertical Scaling

### Vertical Scaling (Scale Up)

Adding more resources (CPU, RAM, storage) to a single machine.

| Aspect | Details |
|--------|---------|
| **Pros** | Simple, no code changes, no distributed complexity |
| **Cons** | Hardware limits (~128 cores, 12TB RAM), single point of failure, expensive |
| **Use When** | Quick fix, small-medium workloads, databases that don't shard easily |
| **Limits** | AWS largest instance: `u-24tb1.metal` (448 vCPUs, 24TB RAM) ~$200/hr |

### Horizontal Scaling (Scale Out)

Adding more machines to distribute the load.

| Aspect | Details |
|--------|---------|
| **Pros** | Near-infinite scale, fault tolerance, cost-effective at scale |
| **Cons** | Distributed complexity, data consistency challenges, network overhead |
| **Use When** | High traffic, need fault tolerance, stateless services |
| **Examples** | Web servers, API gateways, worker pools |

### Decision Matrix

```
Traffic < 10K QPS AND single DB sufficient → Start Vertical
Traffic > 10K QPS OR need HA → Go Horizontal
Stateless services → Always Horizontal-ready
Stateful services → Consider managed solutions (RDS, ElastiCache)
```

### Spring Boot Stateless Design

```java
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    // NO instance state - stateless by design
    private final OrderService orderService;

    // Constructor injection - thread-safe
    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(@RequestBody OrderRequest request) {
        // Session data from token, not server memory
        // Each request is independent - can hit any server
        return ResponseEntity.ok(orderService.create(request));
    }
}
```

---

## 2. Load Balancing Strategies

### Round Robin

Distributes requests sequentially across servers.

```
Request 1 → Server A
Request 2 → Server B
Request 3 → Server C
Request 4 → Server A (cycle repeats)
```

| Aspect | Details |
|--------|---------|
| **Best For** | Homogeneous servers, similar request costs |
| **Avoid When** | Servers have different capacities, long-lived connections |
| **Implementation** | NGINX default, AWS ALB default |

**NGINX Configuration:**
```nginx
upstream backend {
    server 10.0.0.1:8080;
    server 10.0.0.2:8080;
    server 10.0.0.3:8080;
}
```

### Weighted Round Robin

Assigns different weights based on server capacity.

```nginx
upstream backend {
    server 10.0.0.1:8080 weight=5;  # 50% traffic (8 cores)
    server 10.0.0.2:8080 weight=3;  # 30% traffic (4 cores)
    server 10.0.0.3:8080 weight=2;  # 20% traffic (2 cores)
}
```

### Least Connections

Routes to server with fewest active connections.

```nginx
upstream backend {
    least_conn;
    server 10.0.0.1:8080;
    server 10.0.0.2:8080;
    server 10.0.0.3:8080;
}
```

| Aspect | Details |
|--------|---------|
| **Best For** | Variable request duration, WebSocket, long-polling |
| **Avoid When** | Need sticky sessions without external session store |

### IP Hash (Sticky Sessions)

Same client IP always routes to same server.

```nginx
upstream backend {
    ip_hash;
    server 10.0.0.1:8080;
    server 10.0.0.2:8080;
}
```

| Aspect | Details |
|--------|---------|
| **Best For** | Legacy apps with server-side sessions |
| **Problem** | Server failure loses sessions, uneven distribution |
| **Better Alternative** | External session store (Redis) + Round Robin |

### Consistent Hashing

Minimizes redistribution when servers are added/removed.

```
Hash Ring: 0 ←──────────────────────→ 2^32
           |    S1    |    S2    |    S3    |

Key "user123" hashes to position → routes to next server clockwise
```

| Aspect | Details |
|--------|---------|
| **Best For** | Caching layers, distributed caches, sharding |
| **Key Benefit** | Adding/removing server only redistributes K/N keys |
| **Virtual Nodes** | Use 100-200 virtual nodes per physical server for even distribution |

**Java Implementation:**
```java
public class ConsistentHash<T> {
    private final TreeMap<Long, T> ring = new TreeMap<>();
    private final int virtualNodes;
    private final HashFunction hashFunction;

    public ConsistentHash(int virtualNodes, Collection<T> nodes) {
        this.virtualNodes = virtualNodes;
        this.hashFunction = Hashing.murmur3_128();
        nodes.forEach(this::addNode);
    }

    public void addNode(T node) {
        for (int i = 0; i < virtualNodes; i++) {
            long hash = hash(node.toString() + "-" + i);
            ring.put(hash, node);
        }
    }

    public T getNode(String key) {
        if (ring.isEmpty()) return null;
        long hash = hash(key);
        // Find first node clockwise from hash position
        Map.Entry<Long, T> entry = ring.ceilingEntry(hash);
        return (entry != null) ? entry.getValue() : ring.firstEntry().getValue();
    }

    private long hash(String key) {
        return hashFunction.hashString(key, StandardCharsets.UTF_8).asLong();
    }
}
```

### Health Checks

```nginx
upstream backend {
    server 10.0.0.1:8080 max_fails=3 fail_timeout=30s;
    server 10.0.0.2:8080 max_fails=3 fail_timeout=30s;

    # Active health checks (NGINX Plus)
    health_check interval=5s fails=3 passes=2;
}
```

**Spring Boot Actuator Health Endpoint:**
```yaml
management:
  endpoints:
    web:
      exposure:
        include: health
  endpoint:
    health:
      show-details: always
      probes:
        enabled: true
  health:
    livenessState:
      enabled: true
    readinessState:
      enabled: true
```

---

## 3. Caching Strategies

### Cache-Aside (Lazy Loading)

Application manages cache explicitly. Most common pattern.

```
Read:
1. Check cache
2. If miss → read from DB → write to cache → return
3. If hit → return cached value

Write:
1. Write to DB
2. Invalidate cache (or let it expire)
```

**Spring Boot Implementation:**
```java
@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository repository;
    private final RedisTemplate<String, Product> redisTemplate;

    private static final String CACHE_PREFIX = "product:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);

    public Product getById(Long id) {
        String key = CACHE_PREFIX + id;

        // 1. Check cache
        Product cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            return cached;
        }

        // 2. Cache miss - load from DB
        Product product = repository.findById(id)
            .orElseThrow(() -> new ProductNotFoundException(id));

        // 3. Populate cache
        redisTemplate.opsForValue().set(key, product, CACHE_TTL);

        return product;
    }

    @Transactional
    public Product update(Long id, ProductUpdateRequest request) {
        Product product = repository.findById(id)
            .orElseThrow(() -> new ProductNotFoundException(id));

        product.setName(request.getName());
        product.setPrice(request.getPrice());

        // 1. Write to DB
        Product saved = repository.save(product);

        // 2. Invalidate cache
        redisTemplate.delete(CACHE_PREFIX + id);

        return saved;
    }
}
```

| Aspect | Details |
|--------|---------|
| **Pros** | Simple, only cache what's needed, resilient to cache failure |
| **Cons** | Cache miss penalty, potential stale data, cache stampede |
| **TTL Recommendation** | 5-30 minutes for frequently changing data |

### Write-Through

Every write goes to both cache and DB synchronously.

```
Write:
1. Write to cache
2. Cache writes to DB (synchronously)
3. Return success

Read:
1. Always read from cache (guaranteed fresh)
```

**Implementation:**
```java
@Service
public class WriteThoughProductService {

    private final ProductRepository repository;
    private final RedisTemplate<String, Product> redisTemplate;

    @Transactional
    public Product save(Product product) {
        // Write to DB first (source of truth)
        Product saved = repository.save(product);

        // Immediately update cache
        String key = "product:" + saved.getId();
        redisTemplate.opsForValue().set(key, saved, Duration.ofHours(1));

        return saved;
    }
}
```

| Aspect | Details |
|--------|---------|
| **Pros** | Cache always consistent, no stale reads |
| **Cons** | Write latency (2 writes), cache full of unused data |
| **Use When** | Read-heavy workloads, consistency critical |

### Write-Behind (Write-Back)

Write to cache immediately, asynchronously persist to DB.

```
Write:
1. Write to cache
2. Return success immediately
3. Background process persists to DB (batched/delayed)

Read:
1. Read from cache
```

**Implementation with Spring:**
```java
@Service
@RequiredArgsConstructor
public class WriteBehindService {

    private final RedisTemplate<String, Product> redisTemplate;
    private final ProductRepository repository;

    // Queue for pending writes
    private final BlockingQueue<Product> writeQueue = new LinkedBlockingQueue<>();

    public void save(Product product) {
        // 1. Write to cache immediately
        redisTemplate.opsForValue().set("product:" + product.getId(), product);

        // 2. Queue for async persistence
        writeQueue.offer(product);
    }

    // Background writer - runs every 5 seconds
    @Scheduled(fixedDelay = 5000)
    public void flushToDatabase() {
        List<Product> batch = new ArrayList<>();
        writeQueue.drainTo(batch, 100);  // Max 100 items per batch

        if (!batch.isEmpty()) {
            repository.saveAll(batch);
            log.info("Persisted {} products to database", batch.size());
        }
    }
}
```

| Aspect | Details |
|--------|---------|
| **Pros** | Lowest write latency, batch writes efficient |
| **Cons** | Data loss risk if cache fails, complexity |
| **Use When** | High write throughput, eventual consistency acceptable |
| **Data Loss Mitigation** | Redis AOF persistence, write-ahead log |

### Cache Invalidation Strategies

**1. Time-Based (TTL)**
```java
redisTemplate.opsForValue().set(key, value, Duration.ofMinutes(15));
```

**2. Event-Based Invalidation**
```java
@Component
@RequiredArgsConstructor
public class CacheInvalidationListener {

    private final RedisTemplate<String, Object> redisTemplate;

    @EventListener
    @Async
    public void onProductUpdated(ProductUpdatedEvent event) {
        redisTemplate.delete("product:" + event.getProductId());
        redisTemplate.delete("product:list");  // Invalidate list cache
    }

    @KafkaListener(topics = "product-updates")
    public void onProductUpdateMessage(ProductUpdateMessage message) {
        // Cross-service cache invalidation
        redisTemplate.delete("product:" + message.getProductId());
    }
}
```

**3. Version-Based (Cache Tags)**
```java
public class VersionedCache {

    private final RedisTemplate<String, String> redisTemplate;

    public String get(String key) {
        String versionKey = "version:" + key;
        String currentVersion = redisTemplate.opsForValue().get(versionKey);
        String versionedKey = key + ":v" + currentVersion;
        return redisTemplate.opsForValue().get(versionedKey);
    }

    public void invalidate(String key) {
        // Increment version - old cached values become orphaned
        redisTemplate.opsForValue().increment("version:" + key);
    }
}
```

### Cache Stampede Prevention

When cache expires, many requests hit DB simultaneously.

**Solution 1: Mutex Lock**
```java
public Product getWithLock(Long id) {
    String key = "product:" + id;
    String lockKey = "lock:" + key;

    Product cached = redisTemplate.opsForValue().get(key);
    if (cached != null) {
        return cached;
    }

    // Try to acquire lock
    Boolean acquired = redisTemplate.opsForValue()
        .setIfAbsent(lockKey, "1", Duration.ofSeconds(10));

    if (Boolean.TRUE.equals(acquired)) {
        try {
            // Double-check after acquiring lock
            cached = redisTemplate.opsForValue().get(key);
            if (cached != null) return cached;

            // Load from DB and cache
            Product product = repository.findById(id).orElseThrow();
            redisTemplate.opsForValue().set(key, product, Duration.ofMinutes(30));
            return product;
        } finally {
            redisTemplate.delete(lockKey);
        }
    } else {
        // Wait and retry
        Thread.sleep(50);
        return getWithLock(id);
    }
}
```

**Solution 2: Probabilistic Early Expiration**
```java
public Product getWithEarlyExpiration(Long id) {
    String key = "product:" + id;
    CachedValue<Product> cached = getCachedWithExpiry(key);

    if (cached != null) {
        // Probabilistically refresh before expiry
        long ttlRemaining = cached.getExpiresAt() - System.currentTimeMillis();
        double probability = Math.exp(-ttlRemaining / 60000.0);  // Increase as TTL decreases

        if (Math.random() < probability) {
            // Background refresh
            CompletableFuture.runAsync(() -> refreshCache(id));
        }
        return cached.getValue();
    }

    return loadAndCache(id);
}
```

### Redis Configuration for Spring Boot

```yaml
spring:
  redis:
    host: redis-cluster.example.com
    port: 6379
    password: ${REDIS_PASSWORD}
    timeout: 2000ms
    lettuce:
      pool:
        max-active: 50
        max-idle: 10
        min-idle: 5
        max-wait: 1000ms
      cluster:
        refresh:
          adaptive: true
          period: 30s
```

```java
@Configuration
@EnableCaching
public class RedisConfig {

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory factory) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
            .entryTtl(Duration.ofMinutes(30))
            .serializeKeysWith(RedisSerializationContext.SerializationPair
                .fromSerializer(new StringRedisSerializer()))
            .serializeValuesWith(RedisSerializationContext.SerializationPair
                .fromSerializer(new GenericJackson2JsonRedisSerializer()))
            .disableCachingNullValues();

        Map<String, RedisCacheConfiguration> cacheConfigs = new HashMap<>();
        cacheConfigs.put("products", config.entryTtl(Duration.ofHours(1)));
        cacheConfigs.put("users", config.entryTtl(Duration.ofMinutes(15)));
        cacheConfigs.put("sessions", config.entryTtl(Duration.ofHours(24)));

        return RedisCacheManager.builder(factory)
            .cacheDefaults(config)
            .withInitialCacheConfigurations(cacheConfigs)
            .build();
    }
}
```

**Using Spring Cache Abstraction:**
```java
@Service
@CacheConfig(cacheNames = "products")
public class ProductService {

    @Cacheable(key = "#id")
    public Product getById(Long id) {
        return repository.findById(id).orElseThrow();
    }

    @CachePut(key = "#result.id")
    public Product update(Long id, ProductUpdateRequest request) {
        // Update and return - result is cached
    }

    @CacheEvict(key = "#id")
    public void delete(Long id) {
        repository.deleteById(id);
    }

    @CacheEvict(allEntries = true)
    public void clearCache() {
        // Clears entire products cache
    }
}
```

---

## 4. Database Scaling

### Read Replicas

```
                    ┌─────────────────┐
                    │   Application   │
                    └────────┬────────┘
                             │
              ┌──────────────┴──────────────┐
              │                             │
        ┌─────▼─────┐                 ┌─────▼─────┐
        │  Primary  │  ──Replication──▶  Replica  │
        │  (Write)  │                 │  (Read)   │
        └───────────┘                 └───────────┘
```

**Spring Boot Configuration:**
```yaml
spring:
  datasource:
    primary:
      url: jdbc:mysql://primary.db.example.com:3306/orders
      username: write_user
      password: ${DB_WRITE_PASSWORD}
    replica:
      url: jdbc:mysql://replica.db.example.com:3306/orders
      username: read_user
      password: ${DB_READ_PASSWORD}
```

```java
@Configuration
public class DataSourceConfig {

    @Bean
    @Primary
    public DataSource routingDataSource(
            @Qualifier("primaryDataSource") DataSource primary,
            @Qualifier("replicaDataSource") DataSource replica) {

        Map<Object, Object> targetDataSources = new HashMap<>();
        targetDataSources.put(DataSourceType.PRIMARY, primary);
        targetDataSources.put(DataSourceType.REPLICA, replica);

        RoutingDataSource routingDataSource = new RoutingDataSource();
        routingDataSource.setTargetDataSources(targetDataSources);
        routingDataSource.setDefaultTargetDataSource(primary);

        return routingDataSource;
    }
}

public class RoutingDataSource extends AbstractRoutingDataSource {
    @Override
    protected Object determineCurrentLookupKey() {
        return TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ? DataSourceType.REPLICA
            : DataSourceType.PRIMARY;
    }
}
```

**Usage with @Transactional:**
```java
@Service
public class OrderService {

    @Transactional(readOnly = true)  // Routes to replica
    public Order getById(Long id) {
        return repository.findById(id).orElseThrow();
    }

    @Transactional  // Routes to primary
    public Order create(OrderRequest request) {
        return repository.save(mapper.toEntity(request));
    }
}
```

| Aspect | Details |
|--------|---------|
| **Replication Lag** | Typically 10-100ms, can be seconds under load |
| **Read-After-Write** | May need to read from primary after write |
| **Replica Count** | Start with 1-2, add based on read QPS |

### Sharding Strategies

**Range-Based Sharding:**
```
Shard 1: user_id 1 - 1,000,000
Shard 2: user_id 1,000,001 - 2,000,000
Shard 3: user_id 2,000,001 - 3,000,000
```

| Pros | Cons |
|------|------|
| Simple to implement | Hot spots (new users on latest shard) |
| Range queries efficient | Uneven data distribution over time |

**Hash-Based Sharding:**
```java
public int getShardId(Long userId, int totalShards) {
    return Math.abs(userId.hashCode() % totalShards);
}
```

| Pros | Cons |
|------|------|
| Even distribution | Range queries require scatter-gather |
| No hot spots | Resharding is complex |

**Geographic Sharding:**
```
US-West: Users in CA, OR, WA
US-East: Users in NY, NJ, PA
EU-West: Users in UK, DE, FR
```

| Pros | Cons |
|------|------|
| Low latency for users | Cross-region queries complex |
| Data locality compliance | User migration between regions |

**Sharding Implementation:**
```java
@Service
public class ShardingService {

    private final Map<Integer, DataSource> shardDataSources;
    private final int totalShards;

    public DataSource getShardForUser(Long userId) {
        int shardId = (int) (userId % totalShards);
        return shardDataSources.get(shardId);
    }

    // Cross-shard query
    public List<Order> getOrdersForUsers(List<Long> userIds) {
        // Group by shard
        Map<Integer, List<Long>> shardToUsers = userIds.stream()
            .collect(Collectors.groupingBy(id -> (int) (id % totalShards)));

        // Parallel query each shard
        return shardToUsers.entrySet().parallelStream()
            .flatMap(entry -> {
                DataSource ds = shardDataSources.get(entry.getKey());
                return queryOrders(ds, entry.getValue()).stream();
            })
            .collect(Collectors.toList());
    }
}
```

### Connection Pooling (HikariCP)

```yaml
spring:
  datasource:
    hikari:
      # Pool sizing
      maximum-pool-size: 20
      minimum-idle: 5

      # Timeouts
      connection-timeout: 30000      # 30 seconds
      idle-timeout: 600000           # 10 minutes
      max-lifetime: 1800000          # 30 minutes

      # Validation
      validation-timeout: 5000
      leak-detection-threshold: 60000  # Log if connection held > 60s

      # Performance
      auto-commit: false
      pool-name: OrderServicePool
```

**Pool Size Calculation:**
```
Optimal Pool Size = (core_count * 2) + effective_spindle_count

For SSD with 4-core server:
Pool Size = (4 * 2) + 1 = 9 connections

For typical web app:
Pool Size = 10-20 connections per instance
Total = Pool Size * Number of Instances
```

| Pool Size | Use Case |
|-----------|----------|
| 5-10 | Low traffic, simple queries |
| 10-20 | Medium traffic, typical CRUD |
| 20-50 | High traffic, connection-heavy |
| 50+ | Usually indicates a problem - optimize queries first |

---

## 5. Message Queues

### Apache Kafka

**Architecture:**
```
┌──────────────────────────────────────────────────────────────┐
│                         KAFKA CLUSTER                        │
│  ┌─────────────────────────────────────────────────────────┐ │
│  │                    Topic: orders                        │ │
│  │  ┌──────────┐  ┌──────────┐  ┌──────────┐              │ │
│  │  │Partition0│  │Partition1│  │Partition2│              │ │
│  │  │ Leader:1 │  │ Leader:2 │  │ Leader:3 │              │ │
│  │  │Replica:2 │  │Replica:3 │  │Replica:1 │              │ │
│  │  └──────────┘  └──────────┘  └──────────┘              │ │
│  └─────────────────────────────────────────────────────────┘ │
└──────────────────────────────────────────────────────────────┘
            ▲                                    │
            │                                    ▼
     ┌──────┴──────┐                    ┌───────────────┐
     │  Producer   │                    │Consumer Group │
     │ (Order API) │                    │  ┌─────────┐  │
     └─────────────┘                    │  │Consumer1│──┤ P0
                                        │  │Consumer2│──┤ P1
                                        │  │Consumer3│──┤ P2
                                        │  └─────────┘  │
                                        └───────────────┘
```

**Spring Kafka Configuration:**
```yaml
spring:
  kafka:
    bootstrap-servers: kafka1:9092,kafka2:9092,kafka3:9092
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.springframework.kafka.support.serializer.JsonSerializer
      acks: all
      retries: 3
      properties:
        enable.idempotence: true
        max.in.flight.requests.per.connection: 5
    consumer:
      group-id: order-service
      auto-offset-reset: earliest
      enable-auto-commit: false
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.springframework.kafka.support.serializer.JsonDeserializer
      properties:
        isolation.level: read_committed
```

**Producer with Exactly-Once:**
```java
@Service
@RequiredArgsConstructor
public class OrderEventProducer {

    private final KafkaTemplate<String, OrderEvent> kafkaTemplate;

    @Transactional
    public void publishOrderCreated(Order order) {
        OrderEvent event = OrderEvent.builder()
            .eventId(UUID.randomUUID().toString())
            .eventType("ORDER_CREATED")
            .orderId(order.getId())
            .customerId(order.getCustomerId())
            .amount(order.getTotalAmount())
            .timestamp(Instant.now())
            .build();

        // Partition by customerId for ordering guarantee
        kafkaTemplate.send("orders", order.getCustomerId().toString(), event)
            .whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish order event: {}", order.getId(), ex);
                } else {
                    log.info("Published order event to partition {}",
                        result.getRecordMetadata().partition());
                }
            });
    }
}
```

**Consumer with Manual Commit:**
```java
@Component
@RequiredArgsConstructor
public class OrderEventConsumer {

    private final OrderProcessingService processingService;

    @KafkaListener(
        topics = "orders",
        groupId = "order-processor",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void consume(
            @Payload OrderEvent event,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset,
            Acknowledgment ack) {

        try {
            log.info("Processing event: {} from partition: {}, offset: {}",
                event.getEventId(), partition, offset);

            // Idempotent processing
            if (processingService.isProcessed(event.getEventId())) {
                log.info("Event already processed: {}", event.getEventId());
                ack.acknowledge();
                return;
            }

            processingService.process(event);
            ack.acknowledge();

        } catch (RetryableException e) {
            // Don't ack - will be redelivered
            log.warn("Retryable error processing event: {}", event.getEventId(), e);
            throw e;
        } catch (Exception e) {
            // Send to DLQ
            log.error("Non-retryable error, sending to DLQ: {}", event.getEventId(), e);
            sendToDeadLetterQueue(event, e);
            ack.acknowledge();
        }
    }
}
```

**Partition Strategy:**
```java
public class OrderPartitioner implements Partitioner {

    @Override
    public int partition(String topic, Object key, byte[] keyBytes,
                         Object value, byte[] valueBytes, Cluster cluster) {
        List<PartitionInfo> partitions = cluster.partitionsForTopic(topic);
        int numPartitions = partitions.size();

        if (key == null) {
            // Round-robin for null keys
            return ThreadLocalRandom.current().nextInt(numPartitions);
        }

        // Consistent hashing by key
        return Math.abs(key.hashCode() % numPartitions);
    }
}
```

| Concept | Kafka Details |
|---------|---------------|
| **Partitions** | Unit of parallelism; messages ordered within partition |
| **Consumer Groups** | Each partition consumed by exactly one consumer in group |
| **Replication Factor** | 3 for production (tolerates 2 broker failures) |
| **Retention** | 7 days default, configurable per topic |
| **Exactly-Once** | enable.idempotence=true + transactional producer |

### RabbitMQ

**Exchange Types:**
```
Direct Exchange:    Route by exact routing key match
Fanout Exchange:    Broadcast to all bound queues
Topic Exchange:     Route by routing key pattern (*.orders.#)
Headers Exchange:   Route by message headers
```

**Spring AMQP Configuration:**
```yaml
spring:
  rabbitmq:
    host: rabbitmq.example.com
    port: 5672
    username: ${RABBITMQ_USER}
    password: ${RABBITMQ_PASS}
    virtual-host: /production
    listener:
      simple:
        acknowledge-mode: manual
        prefetch: 10
        retry:
          enabled: true
          max-attempts: 3
          initial-interval: 1000ms
          multiplier: 2.0
```

**Producer:**
```java
@Service
@RequiredArgsConstructor
public class NotificationProducer {

    private final RabbitTemplate rabbitTemplate;

    public void sendEmailNotification(EmailNotification notification) {
        rabbitTemplate.convertAndSend(
            "notifications.exchange",    // Exchange
            "notification.email",        // Routing key
            notification,
            message -> {
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                message.getMessageProperties().setMessageId(UUID.randomUUID().toString());
                return message;
            }
        );
    }
}
```

**Consumer with Acknowledgement:**
```java
@Component
@RequiredArgsConstructor
public class EmailConsumer {

    private final EmailService emailService;

    @RabbitListener(queues = "email.queue")
    public void consume(EmailNotification notification, Channel channel,
                        @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) {
        try {
            emailService.send(notification);
            channel.basicAck(deliveryTag, false);
        } catch (RetryableException e) {
            // Requeue for retry
            channel.basicNack(deliveryTag, false, true);
        } catch (Exception e) {
            // Reject and send to DLX
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
```

**Dead Letter Queue Setup:**
```java
@Configuration
public class RabbitMQConfig {

    @Bean
    public Queue emailQueue() {
        return QueueBuilder.durable("email.queue")
            .withArgument("x-dead-letter-exchange", "dlx.exchange")
            .withArgument("x-dead-letter-routing-key", "dlx.email")
            .withArgument("x-message-ttl", 86400000)  // 24 hours
            .build();
    }

    @Bean
    public Queue deadLetterQueue() {
        return QueueBuilder.durable("email.dlq").build();
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange("dlx.exchange");
    }

    @Bean
    public Binding deadLetterBinding() {
        return BindingBuilder.bind(deadLetterQueue())
            .to(deadLetterExchange())
            .with("dlx.email");
    }
}
```

### When to Use Which

| Criteria | Kafka | RabbitMQ |
|----------|-------|----------|
| **Throughput** | 1M+ msg/sec | 50K msg/sec |
| **Latency** | Higher (batching) | Lower (immediate) |
| **Message Replay** | Yes (retention) | No |
| **Ordering** | Per partition | Per queue |
| **Routing Flexibility** | Limited | Extensive |
| **Message Priority** | No | Yes |
| **Use Case** | Event streaming, logs, analytics | Task queues, notifications, RPC |

**Decision Guide:**
```
Need message replay → Kafka
Need complex routing → RabbitMQ
Need very high throughput → Kafka
Need message priority → RabbitMQ
Building event-driven microservices → Kafka
Building traditional work queues → RabbitMQ
```

---

## 6. Rate Limiting

### Token Bucket Algorithm

```
Bucket capacity: 100 tokens
Refill rate: 10 tokens/second

Request arrives:
1. If tokens available → consume 1 token, allow request
2. If no tokens → reject request (429)
```

**Java Implementation:**
```java
public class TokenBucket {

    private final long capacity;
    private final double refillRate;  // tokens per millisecond
    private double tokens;
    private long lastRefillTime;

    public TokenBucket(long capacity, long refillPerSecond) {
        this.capacity = capacity;
        this.refillRate = refillPerSecond / 1000.0;
        this.tokens = capacity;
        this.lastRefillTime = System.currentTimeMillis();
    }

    public synchronized boolean tryAcquire() {
        refill();
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }

    private void refill() {
        long now = System.currentTimeMillis();
        double tokensToAdd = (now - lastRefillTime) * refillRate;
        tokens = Math.min(capacity, tokens + tokensToAdd);
        lastRefillTime = now;
    }
}
```

### Sliding Window Counter

More accurate than fixed window, prevents burst at window boundaries.

```
Window size: 1 minute
Current time: 01:30:15

Previous window (01:29:00 - 01:30:00): 80 requests
Current window (01:30:00 - 01:31:00): 20 requests

Weight for previous: (60 - 15) / 60 = 0.75
Weighted count: (80 * 0.75) + 20 = 80 requests
```

**Redis Implementation:**
```java
@Component
@RequiredArgsConstructor
public class SlidingWindowRateLimiter {

    private final StringRedisTemplate redisTemplate;

    private static final int WINDOW_SIZE_SECONDS = 60;
    private static final int MAX_REQUESTS = 100;

    public boolean isAllowed(String clientId) {
        long now = System.currentTimeMillis();
        String key = "ratelimit:" + clientId;

        // Use sorted set with timestamp as score
        String member = now + ":" + UUID.randomUUID();

        // Execute atomically with Lua script
        String script = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            local member = ARGV[4]

            -- Remove old entries
            redis.call('ZREMRANGEBYSCORE', key, 0, now - window * 1000)

            -- Count current entries
            local count = redis.call('ZCARD', key)

            if count < limit then
                redis.call('ZADD', key, now, member)
                redis.call('EXPIRE', key, window)
                return 1
            else
                return 0
            end
        """;

        Long result = redisTemplate.execute(
            new DefaultRedisScript<>(script, Long.class),
            List.of(key),
            String.valueOf(now),
            String.valueOf(WINDOW_SIZE_SECONDS),
            String.valueOf(MAX_REQUESTS),
            member
        );

        return result != null && result == 1;
    }
}
```

### Spring Boot Rate Limiter with Bucket4j

```xml
<dependency>
    <groupId>com.github.vladimir-bukhtoyarov</groupId>
    <artifactId>bucket4j-core</artifactId>
    <version>8.1.0</version>
</dependency>
```

```java
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String clientId = getClientId(request);
        Bucket bucket = buckets.computeIfAbsent(clientId, this::createBucket);

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);

        if (probe.isConsumed()) {
            response.setHeader("X-Rate-Limit-Remaining",
                String.valueOf(probe.getRemainingTokens()));
            filterChain.doFilter(request, response);
        } else {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("X-Rate-Limit-Retry-After-Seconds",
                String.valueOf(probe.getNanosToWaitForRefill() / 1_000_000_000));
            response.getWriter().write("Rate limit exceeded");
        }
    }

    private Bucket createBucket(String clientId) {
        return Bucket.builder()
            .addLimit(Bandwidth.classic(100, Refill.greedy(100, Duration.ofMinutes(1))))
            .addLimit(Bandwidth.classic(1000, Refill.greedy(1000, Duration.ofHours(1))))
            .build();
    }

    private String getClientId(HttpServletRequest request) {
        // API key or IP address
        String apiKey = request.getHeader("X-API-Key");
        return apiKey != null ? apiKey : request.getRemoteAddr();
    }
}
```

### Distributed Rate Limiting with Redis

```java
@Service
@RequiredArgsConstructor
public class DistributedRateLimiter {

    private final RedissonClient redisson;

    public boolean isAllowed(String key, int limit, Duration window) {
        RRateLimiter rateLimiter = redisson.getRateLimiter(key);

        // Initialize if not exists
        rateLimiter.trySetRate(
            RateType.OVERALL,
            limit,
            window.toMillis(),
            RateIntervalUnit.MILLISECONDS
        );

        return rateLimiter.tryAcquire(1);
    }
}
```

---

## 7. Backpressure Handling

### What is Backpressure?

When producers generate data faster than consumers can process.

```
Producer (1000 req/s) ──→ Queue ──→ Consumer (100 req/s)
                           │
                           ▼
                    Queue grows unbounded
                           │
                           ▼
                    OOM / System crash
```

### Strategies

**1. Bounded Queues (Drop Oldest/Newest)**
```java
@Bean
public ThreadPoolTaskExecutor asyncExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(10);
    executor.setMaxPoolSize(50);
    executor.setQueueCapacity(100);  // Bounded queue

    // What happens when queue is full
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
    // Options:
    // - CallerRunsPolicy: Execute in caller's thread (slows producer)
    // - AbortPolicy: Throw exception
    // - DiscardPolicy: Silently discard
    // - DiscardOldestPolicy: Discard oldest, add new

    return executor;
}
```

**2. Reactive Streams Backpressure**
```java
@Service
public class ReactiveOrderProcessor {

    public Flux<ProcessedOrder> processOrders(Flux<Order> orders) {
        return orders
            .onBackpressureBuffer(1000,
                order -> log.warn("Dropped order: {}", order.getId()),
                BufferOverflowStrategy.DROP_OLDEST)
            .flatMap(this::processOrder, 10)  // Max 10 concurrent
            .onErrorContinue((ex, order) ->
                log.error("Failed to process: {}", order, ex));
    }

    @RateLimiter(name = "orderProcessor", fallbackMethod = "fallback")
    private Mono<ProcessedOrder> processOrder(Order order) {
        return Mono.fromCallable(() -> heavyProcessing(order))
            .subscribeOn(Schedulers.boundedElastic());
    }
}
```

**3. Circuit Breaker (Resilience4j)**
```yaml
resilience4j:
  circuitbreaker:
    instances:
      paymentService:
        slidingWindowSize: 100
        failureRateThreshold: 50
        waitDurationInOpenState: 30s
        permittedNumberOfCallsInHalfOpenState: 10
        slowCallRateThreshold: 80
        slowCallDurationThreshold: 2s
```

```java
@Service
public class PaymentService {

    @CircuitBreaker(name = "paymentService", fallbackMethod = "paymentFallback")
    @Bulkhead(name = "paymentService", fallbackMethod = "paymentFallback")
    @Retry(name = "paymentService")
    public PaymentResult processPayment(PaymentRequest request) {
        return paymentGateway.charge(request);
    }

    private PaymentResult paymentFallback(PaymentRequest request, Exception ex) {
        log.warn("Payment circuit open, queueing for retry: {}", request.getId());
        paymentRetryQueue.add(request);
        return PaymentResult.queued(request.getId());
    }
}
```

---

## 8. Graceful Degradation

### Feature Flags

```java
@Service
@RequiredArgsConstructor
public class FeatureFlagService {

    private final FeatureFlagRepository repository;
    private final LoadingCache<String, Boolean> cache;

    public boolean isEnabled(String featureName) {
        return cache.get(featureName);
    }
}

@RestController
public class RecommendationController {

    @GetMapping("/recommendations")
    public ResponseEntity<List<Recommendation>> getRecommendations(
            @RequestParam Long userId) {

        if (featureFlags.isEnabled("ML_RECOMMENDATIONS")) {
            return ResponseEntity.ok(mlRecommendationService.getRecommendations(userId));
        } else {
            // Fallback to simple recommendations
            return ResponseEntity.ok(simpleRecommendationService.getPopularItems());
        }
    }
}
```

### Fallback Patterns

```java
@Service
public class ProductService {

    private final ProductApiClient productApi;
    private final ProductCache cache;
    private final StaticProductData staticData;

    public Product getProduct(Long id) {
        // Tier 1: Cache
        Product cached = cache.get(id);
        if (cached != null) {
            return cached;
        }

        // Tier 2: Live API with fallback
        try {
            Product product = productApi.getProduct(id);
            cache.put(id, product);
            return product;
        } catch (ServiceUnavailableException e) {
            log.warn("Product API unavailable, using stale cache");

            // Tier 3: Stale cache (if available)
            Product stale = cache.getStale(id);
            if (stale != null) {
                return stale;
            }

            // Tier 4: Static data
            return staticData.getDefaultProduct(id);
        }
    }
}
```

### Partial Response

```java
@RestController
public class DashboardController {

    @GetMapping("/dashboard")
    public ResponseEntity<DashboardResponse> getDashboard(@RequestParam Long userId) {
        DashboardResponse.DashboardResponseBuilder builder = DashboardResponse.builder();
        List<String> warnings = new ArrayList<>();

        // Each section is independent
        try {
            builder.recentOrders(orderService.getRecent(userId));
        } catch (Exception e) {
            log.warn("Failed to fetch recent orders", e);
            builder.recentOrders(Collections.emptyList());
            warnings.add("Recent orders temporarily unavailable");
        }

        try {
            builder.recommendations(recommendationService.get(userId));
        } catch (Exception e) {
            log.warn("Failed to fetch recommendations", e);
            builder.recommendations(getDefaultRecommendations());
            warnings.add("Personalized recommendations unavailable");
        }

        try {
            builder.notifications(notificationService.getUnread(userId));
        } catch (Exception e) {
            log.warn("Failed to fetch notifications", e);
            builder.notifications(Collections.emptyList());
        }

        return ResponseEntity.ok(
            builder.warnings(warnings).build()
        );
    }
}
```

---

## 9. Deployment Strategies

### Blue-Green Deployment

```
┌─────────────────────────────────────────────────┐
│                 Load Balancer                    │
│                      │                           │
│         ┌───────────┴───────────┐               │
│         ▼                       ▼               │
│   ┌───────────┐           ┌───────────┐        │
│   │   BLUE    │           │   GREEN   │        │
│   │ (Current) │           │  (New)    │        │
│   │  v1.0.0   │           │  v1.1.0   │        │
│   └───────────┘           └───────────┘        │
│        100%                    0%               │
└─────────────────────────────────────────────────┘

After validation:
│   ┌───────────┐           ┌───────────┐        │
│   │   BLUE    │           │   GREEN   │        │
│   │  v1.0.0   │           │  v1.1.0   │        │
│   └───────────┘           └───────────┘        │
│        0%                     100%              │
```

**Implementation with Kubernetes:**
```yaml
# service.yaml - points to active deployment
apiVersion: v1
kind: Service
metadata:
  name: order-service
spec:
  selector:
    app: order-service
    version: green  # Switch to blue for rollback
  ports:
    - port: 80
      targetPort: 8080

# blue-deployment.yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: order-service-blue
spec:
  replicas: 3
  selector:
    matchLabels:
      app: order-service
      version: blue
  template:
    metadata:
      labels:
        app: order-service
        version: blue
```

| Aspect | Details |
|--------|---------|
| **Pros** | Instant rollback, zero downtime |
| **Cons** | Double infrastructure cost, database migrations complex |
| **Rollback** | Change service selector from green to blue |

### Canary Deployment

```
┌─────────────────────────────────────────────────┐
│                 Load Balancer                    │
│                      │                           │
│         ┌───────────┴───────────┐               │
│         ▼                       ▼               │
│   ┌───────────┐           ┌───────────┐        │
│   │  Stable   │           │  Canary   │        │
│   │  v1.0.0   │           │  v1.1.0   │        │
│   │ 10 pods   │           │  1 pod    │        │
│   └───────────┘           └───────────┘        │
│       ~91%                    ~9%               │
└─────────────────────────────────────────────────┘

Progressive: 5% → 10% → 25% → 50% → 100%
```

**Kubernetes with Istio:**
```yaml
apiVersion: networking.istio.io/v1beta1
kind: VirtualService
metadata:
  name: order-service
spec:
  hosts:
    - order-service
  http:
    - match:
        - headers:
            canary:
              exact: "true"
      route:
        - destination:
            host: order-service
            subset: canary
    - route:
        - destination:
            host: order-service
            subset: stable
          weight: 95
        - destination:
            host: order-service
            subset: canary
          weight: 5

---
apiVersion: networking.istio.io/v1beta1
kind: DestinationRule
metadata:
  name: order-service
spec:
  host: order-service
  subsets:
    - name: stable
      labels:
        version: v1.0.0
    - name: canary
      labels:
        version: v1.1.0
```

**Monitoring for Canary:**
```java
@Component
@RequiredArgsConstructor
public class CanaryMetrics {

    private final MeterRegistry meterRegistry;

    public void recordRequest(String version, boolean success, long latencyMs) {
        meterRegistry.counter("http.requests",
            "version", version,
            "status", success ? "success" : "failure"
        ).increment();

        meterRegistry.timer("http.latency", "version", version)
            .record(latencyMs, TimeUnit.MILLISECONDS);
    }
}

// Canary analysis query (Prometheus)
// Error rate comparison:
// sum(rate(http_requests{version="canary",status="failure"}[5m])) /
// sum(rate(http_requests{version="canary"}[5m]))
// vs
// sum(rate(http_requests{version="stable",status="failure"}[5m])) /
// sum(rate(http_requests{version="stable"}[5m]))
```

| Strategy | Use Case |
|----------|----------|
| **Blue-Green** | Database migrations, major changes, need instant rollback |
| **Canary** | Gradual rollout, A/B testing, risk mitigation |
| **Rolling** | Kubernetes default, saves resources, slower rollback |

---

## Quick Reference: Scaling Numbers

| Metric | Small | Medium | Large | Massive |
|--------|-------|--------|-------|---------|
| **DAU** | <10K | 10K-1M | 1M-100M | >100M |
| **QPS** | <100 | 100-10K | 10K-100K | >100K |
| **Storage** | <100GB | 100GB-10TB | 10TB-1PB | >1PB |
| **Team Size** | 1-5 | 5-20 | 20-100 | >100 |

| QPS Level | Architecture |
|-----------|--------------|
| <100 | Single server |
| 100-1K | Multiple servers + LB |
| 1K-10K | Microservices + caching |
| 10K-100K | Sharding + CDN + async |
| >100K | Custom infra + edge |

---

## Checklist: Before Going to Production

- [ ] Load balancer with health checks configured
- [ ] Caching strategy implemented (Redis/Memcached)
- [ ] Database connection pooling optimized
- [ ] Read replicas for read-heavy workloads
- [ ] Rate limiting in place
- [ ] Circuit breakers on external dependencies
- [ ] Graceful degradation fallbacks
- [ ] Blue-green or canary deployment pipeline
- [ ] Monitoring and alerting (Prometheus/Grafana)
- [ ] Distributed tracing (Jaeger/Zipkin)

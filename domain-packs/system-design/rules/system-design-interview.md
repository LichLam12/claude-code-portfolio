# System Design Interview Framework

A comprehensive guide for approaching system design interviews with structured methodology and concrete examples.

---

## 1. Step-by-Step Framework

### The 5-Step Process

```
┌────────────────────────────────────────────────────────────────┐
│  Step 1: REQUIREMENTS (5-10 min)                               │
│  - Functional: What does the system do?                        │
│  - Non-functional: How well must it do it?                     │
├────────────────────────────────────────────────────────────────┤
│  Step 2: ESTIMATION (5 min)                                    │
│  - Scale: Users, QPS, Storage                                  │
│  - Helps drive architecture decisions                          │
├────────────────────────────────────────────────────────────────┤
│  Step 3: HIGH-LEVEL DESIGN (10-15 min)                         │
│  - Draw the architecture                                       │
│  - Identify core components                                    │
├────────────────────────────────────────────────────────────────┤
│  Step 4: DEEP DIVE (15-20 min)                                 │
│  - Focus on 2-3 critical components                            │
│  - Data models, APIs, algorithms                               │
├────────────────────────────────────────────────────────────────┤
│  Step 5: BOTTLENECKS & SOLUTIONS (5 min)                       │
│  - Identify failure points                                     │
│  - Propose solutions                                           │
└────────────────────────────────────────────────────────────────┘
```

---

### Step 1: Clarify Requirements

**Functional Requirements Checklist:**
```
Who are the users?
What actions can users perform?
What are the core features (MVP)?
What features are out of scope?
What is the expected user journey?
```

**Non-Functional Requirements Checklist:**
```
How many users? (DAU/MAU)
How many requests per second?
What is acceptable latency? (P99)
What is the availability requirement? (99.9%? 99.99%?)
Is consistency or availability more important? (CAP)
What is the data retention policy?
Are there regulatory requirements? (GDPR, PCI-DSS)
```

**Example Dialog:**
```
Interviewer: "Design a URL shortener like bit.ly"

You: "Before I start, let me clarify the requirements:

Functional:
- Users can create short URLs from long URLs
- Users can access short URLs which redirect to original
- Can users customize short URLs?
- Do we need analytics (click tracking)?
- Do URLs expire?

Non-functional:
- What's our expected scale? (I'll assume 100M URLs created/month)
- Read-heavy or write-heavy? (Probably 100:1 read to write ratio)
- What latency is acceptable for redirects? (<100ms)
- Do we need 99.99% availability?"
```

---

### Step 2: Estimate Scale

**Always show your math. Even rough estimates demonstrate structured thinking.**

**Template:**
```
Users:
- DAU = X
- Peak concurrent users = DAU * 0.2 (20% online at peak)

QPS:
- Average daily actions per user = Y
- Total daily requests = DAU * Y
- QPS = Daily requests / 86,400
- Peak QPS = QPS * 3 (assume 3x average)

Storage:
- Average object size = Z bytes
- Objects created per day = DAU * actions
- Daily storage = objects * size
- Yearly storage = daily * 365 * 1.2 (20% overhead)
```

---

### Step 3: High-Level Design

**Start simple, then iterate:**

1. Draw clients (web, mobile)
2. Add load balancer
3. Add application servers
4. Add database
5. Add cache if needed
6. Add CDN if serving static content
7. Add message queue if async processing needed

**Basic Template:**
```
┌──────────┐     ┌─────────────┐     ┌──────────────┐
│ Clients  │────▶│Load Balancer│────▶│ API Servers  │
└──────────┘     └─────────────┘     └──────┬───────┘
                                           │
                      ┌────────────────────┼────────────────────┐
                      ▼                    ▼                    ▼
               ┌───────────┐        ┌───────────┐        ┌───────────┐
               │   Cache   │        │ Database  │        │  Queue    │
               │  (Redis)  │        │ (Primary) │        │ (Kafka)   │
               └───────────┘        └─────┬─────┘        └─────┬─────┘
                                          │                    │
                                    ┌─────▼─────┐        ┌─────▼─────┐
                                    │  Replica  │        │  Workers  │
                                    └───────────┘        └───────────┘
```

---

### Step 4: Deep Dive

**Areas to cover (pick 2-3 based on the problem):**

| Component | Key Decisions |
|-----------|---------------|
| **API Design** | REST vs GraphQL, endpoints, versioning |
| **Data Model** | Schema design, relationships, indexes |
| **Database Choice** | SQL vs NoSQL, consistency model |
| **Caching** | What to cache, invalidation strategy |
| **Partitioning** | Sharding key, data distribution |
| **Message Queue** | Pub/sub vs queue, ordering guarantees |
| **Search** | Elasticsearch, indexing strategy |
| **Unique ID Generation** | UUID, Snowflake, database sequence |

---

### Step 5: Bottlenecks & Solutions

**Common Bottlenecks:**

| Bottleneck | Solution |
|------------|----------|
| Single database | Read replicas, sharding |
| High latency | Caching, CDN, edge servers |
| Single point of failure | Redundancy, multi-region |
| Data loss | Replication, backups |
| Thundering herd | Rate limiting, circuit breaker |
| Hot spots | Consistent hashing, pre-splitting |

---

## 2. Back-of-Envelope Calculations

### Key Numbers to Memorize

**Time:**
```
1 day    = 86,400 seconds  ≈ 100,000 seconds
1 week   = 604,800 seconds ≈ 600,000 seconds
1 month  = 2.6M seconds    ≈ 2.5M seconds
1 year   = 31.5M seconds   ≈ 30M seconds
```

**Data:**
```
1 KB  = 1,000 bytes       (10^3)
1 MB  = 1,000,000 bytes   (10^6)
1 GB  = 1,000,000,000     (10^9)
1 TB  = 10^12 bytes
1 PB  = 10^15 bytes

ASCII char = 1 byte
Unicode char = 2-4 bytes
Integer = 4-8 bytes
Timestamp = 8 bytes
UUID = 16 bytes
```

**Latency:**
```
L1 cache reference:           0.5 ns
L2 cache reference:           7 ns
RAM reference:                100 ns
SSD random read:              150 μs
HDD seek:                     10 ms
Round trip same datacenter:   0.5 ms
Round trip cross-continent:   150 ms
```

**Throughput:**
```
SSD sequential read:  550 MB/s
HDD sequential read:  120 MB/s
1 Gbps network:       125 MB/s
10 Gbps network:      1.25 GB/s
```

### QPS Estimation

**Formula:**
```
QPS = (DAU × actions_per_user) / 86,400
Peak QPS = QPS × peak_factor (usually 2-5x)
```

**Example: Twitter-like Service**
```
DAU: 200M users
Actions per user: 5 tweets viewed, 2 tweets posted

Read QPS:
= (200M × 5) / 86,400
= 1B / 86,400
≈ 12,000 QPS (average)
≈ 36,000 QPS (peak, 3x)

Write QPS:
= (200M × 2) / 86,400
= 400M / 86,400
≈ 4,600 QPS (average)
```

### Storage Estimation

**Formula:**
```
Daily storage = objects_per_day × avg_size
Annual storage = daily × 365 × (1 + overhead)
```

**Example: Instagram-like Service**
```
DAU: 100M users
Photos per day per active user: 0.5
Average photo size: 2 MB (after compression)
Photo per day posting rate: 10% of DAU

Daily photos = 100M × 0.1 × 0.5 = 5M photos
Daily storage = 5M × 2 MB = 10 TB/day
Annual storage = 10 TB × 365 = 3.65 PB/year

With metadata (1 KB per photo):
Daily metadata = 5M × 1 KB = 5 GB/day
```

### Bandwidth Estimation

**Formula:**
```
Bandwidth = data_transferred_per_second
          = (requests_per_second × avg_response_size)
```

**Example: Video Streaming**
```
Concurrent viewers: 1M
Average bitrate: 5 Mbps

Total bandwidth = 1M × 5 Mbps = 5 Tbps

CDN distribution (assume 100 edge servers):
Per server = 5 Tbps / 100 = 50 Gbps per edge
```

### Memory Estimation (Cache Sizing)

**Formula:**
```
Cache size = items_to_cache × avg_item_size
Hit rate target: 80-95%
20% of data often accounts for 80% of requests (Pareto)
```

**Example: URL Shortener Cache**
```
Total URLs: 1B
Hot URLs (20%): 200M
URL record size: 500 bytes (short + long URL + metadata)

Cache size = 200M × 500 bytes = 100 GB

Redis cluster:
- 100 GB / 30 GB per node = 4 nodes (with replication: 8 nodes)
```

### Server Estimation

**Formula:**
```
Servers needed = Peak QPS / QPS_per_server
```

**Typical QPS per server:**
```
Simple CRUD API:        1,000 - 5,000 QPS
Complex business logic: 100 - 500 QPS
CPU-intensive:          50 - 200 QPS
```

**Example:**
```
Peak QPS: 50,000
QPS per server: 2,000 (REST API with DB)

Servers needed = 50,000 / 2,000 = 25 servers
With 50% headroom: 38 servers
With redundancy (N+2): 40 servers
```

---

## 3. Common System Design Questions

### Design a Payment System

**Requirements:**
```
Functional:
- Process credit/debit card payments
- Handle refunds
- Support multiple currencies
- Integration with payment providers (Stripe, PayPal)

Non-functional:
- 99.999% availability (5 nines)
- Strong consistency (no double charges)
- PCI-DSS compliance
- Audit trail for all transactions
```

**Estimation:**
```
Daily transactions: 10M
Peak TPS: (10M / 86,400) × 5 = 580 TPS
Average transaction size: 1 KB
Daily storage: 10 GB
```

**High-Level Design:**
```
┌────────────┐     ┌─────────────┐     ┌──────────────┐
│ E-commerce │────▶│ API Gateway │────▶│Payment Service│
│  Service   │     │   + Auth    │     │              │
└────────────┘     └─────────────┘     └──────┬───────┘
                                              │
        ┌─────────────────┬───────────────────┼────────────────────┐
        ▼                 ▼                   ▼                    ▼
┌───────────────┐ ┌───────────────┐ ┌─────────────────┐  ┌─────────────┐
│Idempotency Key│ │ Transaction   │ │Payment Provider │  │   Ledger    │
│    Cache      │ │    Queue      │ │  Integration    │  │  Database   │
│   (Redis)     │ │   (Kafka)     │ │(Stripe/PayPal)  │  │  (Postgres) │
└───────────────┘ └───────────────┘ └─────────────────┘  └─────────────┘
```

**Key Design Decisions:**

1. **Idempotency:** Use idempotency keys to prevent double charges
   ```java
   @PostMapping("/payments")
   public PaymentResponse createPayment(
       @RequestHeader("Idempotency-Key") String idempotencyKey,
       @RequestBody PaymentRequest request) {

       // Check if already processed
       PaymentResponse existing = idempotencyCache.get(idempotencyKey);
       if (existing != null) {
           return existing;
       }

       // Process payment
       PaymentResponse response = paymentService.process(request);
       idempotencyCache.put(idempotencyKey, response, Duration.ofHours(24));
       return response;
   }
   ```

2. **State Machine:** Payment states with valid transitions
   ```
   INITIATED → PROCESSING → COMPLETED
                    ↓
                 FAILED → RETRY
                    ↓
                 REFUND_PENDING → REFUNDED
   ```

3. **Saga Pattern:** For distributed transactions
   ```
   1. Reserve inventory
   2. Charge payment
   3. If payment fails → Release inventory
   4. If success → Confirm order
   ```

4. **Audit Log:** Immutable event log for compliance

---

### Design a URL Shortener

**Requirements:**
```
Functional:
- Create short URL from long URL
- Redirect short URL to original
- Custom aliases (optional)
- Analytics (click count)
- URL expiration

Non-functional:
- 100M URLs created per month
- 10B redirects per month
- Low latency redirects (<50ms)
- High availability (99.9%)
```

**Estimation:**
```
Write QPS: 100M / (30 × 86,400) = 40 QPS
Read QPS: 10B / (30 × 86,400) = 4,000 QPS
Read:Write ratio = 100:1

Storage per URL: 500 bytes (short + long + metadata)
5-year storage: 100M × 12 × 5 × 500 bytes = 3 TB

Short URL length for 100B URLs:
Base62 (a-z, A-Z, 0-9): 62^7 = 3.5 trillion combinations
7 characters is sufficient
```

**High-Level Design:**
```
┌─────────┐     ┌─────────────┐     ┌──────────────┐
│ Client  │────▶│ API Gateway │────▶│ URL Service  │
└─────────┘     └─────────────┘     └──────┬───────┘
     │                                     │
     │          ┌──────────────────────────┼──────────────────┐
     │          ▼                          ▼                  ▼
     │   ┌───────────┐              ┌───────────┐      ┌────────────┐
     │   │   Cache   │              │  Database │      │ ID Service │
     │   │  (Redis)  │              │(Cassandra)│      │(Snowflake) │
     │   └───────────┘              └───────────┘      └────────────┘
     │
     └──────────▶ [CDN for static content]
```

**Key Design Decisions:**

1. **Short URL Generation:**
   ```java
   public class ShortUrlGenerator {
       private static final String BASE62 =
           "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

       public String generate(long id) {
           StringBuilder sb = new StringBuilder();
           while (id > 0) {
               sb.append(BASE62.charAt((int)(id % 62)));
               id /= 62;
           }
           return sb.reverse().toString();
       }
   }
   ```

2. **Database Schema:**
   ```sql
   CREATE TABLE urls (
       short_code VARCHAR(10) PRIMARY KEY,
       long_url VARCHAR(2048) NOT NULL,
       user_id BIGINT,
       created_at TIMESTAMP,
       expires_at TIMESTAMP,
       click_count BIGINT DEFAULT 0
   );

   CREATE INDEX idx_user_urls ON urls(user_id, created_at);
   ```

3. **Caching Strategy:**
   - Cache hot URLs in Redis (90% hit rate expected)
   - TTL: 24 hours for popular URLs
   - Cache-aside pattern for reads

4. **Read Path:**
   ```
   Request → Cache hit? → Return
              ↓ miss
           DB lookup → Cache + Return
   ```

---

### Design a Rate Limiter

**Requirements:**
```
Functional:
- Limit requests per user/IP/API key
- Different limits for different tiers (free/premium)
- Return rate limit headers
- Distributed (works across servers)

Non-functional:
- Low latency overhead (<1ms)
- High accuracy
- Fault tolerant
```

**High-Level Design:**
```
┌─────────┐     ┌─────────────┐     ┌──────────────┐
│ Client  │────▶│Rate Limiter │────▶│ API Servers  │
└─────────┘     │  (Filter)   │     └──────────────┘
                └──────┬──────┘
                       │
                ┌──────▼──────┐
                │    Redis    │
                │  (Counter)  │
                └─────────────┘
```

**Algorithms Comparison:**

| Algorithm | Pros | Cons |
|-----------|------|------|
| Token Bucket | Smooth, handles bursts | Memory per user |
| Leaky Bucket | Constant rate | No burst handling |
| Fixed Window | Simple | Boundary spike issue |
| Sliding Window | Accurate | More complex |

**Sliding Window Implementation:**
```java
public class SlidingWindowRateLimiter {

    private final RedisTemplate<String, String> redis;
    private static final int WINDOW_SIZE_MS = 60000;

    public RateLimitResult checkLimit(String key, int maxRequests) {
        long now = System.currentTimeMillis();
        String redisKey = "rate:" + key;

        // Lua script for atomic operation
        String script = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])

            redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
            local count = redis.call('ZCARD', key)

            if count < limit then
                redis.call('ZADD', key, now, now .. ':' .. math.random())
                redis.call('EXPIRE', key, window / 1000 + 1)
                return {1, limit - count - 1}
            end
            return {0, 0}
            """;

        List<Long> result = redis.execute(script, List.of(redisKey),
            String.valueOf(now), String.valueOf(WINDOW_SIZE_MS),
            String.valueOf(maxRequests));

        return new RateLimitResult(
            result.get(0) == 1,
            result.get(1).intValue(),
            WINDOW_SIZE_MS / 1000
        );
    }
}
```

**Response Headers:**
```
X-RateLimit-Limit: 100
X-RateLimit-Remaining: 45
X-RateLimit-Reset: 1609459200
Retry-After: 30 (when limited)
```

---

### Design a Notification System

**Requirements:**
```
Functional:
- Push notifications (iOS, Android, Web)
- SMS notifications
- Email notifications
- User preferences (opt-in/out per channel)
- Templates for messages
- Scheduling

Non-functional:
- 10M notifications per day
- Delivery within 1 minute
- At-least-once delivery
- Rate limiting to providers
```

**Estimation:**
```
Daily: 10M notifications
Peak: 10M / 86,400 × 5 = 580 notifications/second

Storage:
- Notification record: 1 KB
- Daily: 10 GB
- 30-day retention: 300 GB
```

**High-Level Design:**
```
                    ┌─────────────────────────────────────────┐
                    │           Notification Service          │
                    └────────────────────┬────────────────────┘
                                         │
            ┌────────────────────────────┼────────────────────────────┐
            ▼                            ▼                            ▼
    ┌───────────────┐           ┌───────────────┐           ┌───────────────┐
    │  Push Queue   │           │  Email Queue  │           │  SMS Queue    │
    │   (Kafka)     │           │   (Kafka)     │           │   (Kafka)     │
    └───────┬───────┘           └───────┬───────┘           └───────┬───────┘
            │                           │                           │
            ▼                           ▼                           ▼
    ┌───────────────┐           ┌───────────────┐           ┌───────────────┐
    │ Push Workers  │           │ Email Workers │           │ SMS Workers   │
    │(FCM/APNS/Web) │           │  (SendGrid)   │           │  (Twilio)     │
    └───────────────┘           └───────────────┘           └───────────────┘
```

**Key Components:**

1. **User Preferences:**
   ```java
   @Entity
   public class UserNotificationPreference {
       @Id
       private Long userId;
       private boolean emailEnabled;
       private boolean pushEnabled;
       private boolean smsEnabled;
       private String timezone;
       private LocalTime quietHoursStart;
       private LocalTime quietHoursEnd;
   }
   ```

2. **Template Engine:**
   ```java
   public class NotificationTemplate {
       private String id;
       private String channel; // PUSH, EMAIL, SMS
       private String subject; // for email
       private String body;
       private Map<String, String> placeholders;

       public String render(Map<String, Object> data) {
           String result = body;
           for (Map.Entry<String, Object> entry : data.entrySet()) {
               result = result.replace("{{" + entry.getKey() + "}}",
                   String.valueOf(entry.getValue()));
           }
           return result;
       }
   }
   ```

3. **Rate Limiting per Provider:**
   - FCM: 1,000 messages/second per project
   - APNS: No published limit, but batch recommended
   - Twilio: Account-based limits
   - SendGrid: 100,000/day on free tier

---

### Design an Order Management System

**Requirements:**
```
Functional:
- Create orders with multiple items
- Order lifecycle (pending → paid → shipped → delivered)
- Inventory reservation
- Payment integration
- Order history and search

Non-functional:
- 10,000 orders per hour at peak
- Strong consistency for inventory
- 99.9% availability
- Order history searchable within 2 seconds
```

**Estimation:**
```
Peak: 10,000 orders/hour = 3 orders/second
Average items per order: 3
Peak write TPS: 9 (order items)
Peak read TPS: 30 (order views)

Storage per order: 2 KB
Daily orders: 50,000
Monthly storage: 3 GB
```

**High-Level Design:**
```
┌────────────┐     ┌─────────────┐     ┌──────────────┐
│ Web/Mobile │────▶│ API Gateway │────▶│Order Service │
└────────────┘     └─────────────┘     └──────┬───────┘
                                              │
        ┌─────────────────┬───────────────────┼───────────────────┐
        ▼                 ▼                   ▼                   ▼
┌───────────────┐ ┌───────────────┐ ┌─────────────────┐ ┌─────────────────┐
│  Inventory    │ │   Payment     │ │   Notification  │ │  Order History  │
│   Service     │ │   Service     │ │    Service      │ │(Elasticsearch)  │
└───────┬───────┘ └───────────────┘ └─────────────────┘ └─────────────────┘
        │
┌───────▼───────┐
│   PostgreSQL  │
│  (Inventory)  │
└───────────────┘
```

**Order State Machine:**
```
CREATED → INVENTORY_RESERVED → PAYMENT_PENDING → PAID → SHIPPED → DELIVERED
    ↓            ↓                   ↓            ↓
 CANCELLED  RESERVATION_FAILED  PAYMENT_FAILED  RETURNED
```

**Key Design Decisions:**

1. **Saga Pattern for Order Creation:**
   ```java
   @Service
   public class CreateOrderSaga {

       public Order execute(CreateOrderCommand command) {
           Order order = orderRepository.save(Order.create(command));

           try {
               // Step 1: Reserve inventory
               inventoryService.reserve(order.getItems());
               order.setStatus(OrderStatus.INVENTORY_RESERVED);

               // Step 2: Process payment
               paymentService.charge(order.getPaymentDetails());
               order.setStatus(OrderStatus.PAID);

               // Step 3: Send confirmation
               notificationService.sendOrderConfirmation(order);

               return orderRepository.save(order);

           } catch (InventoryException e) {
               order.setStatus(OrderStatus.RESERVATION_FAILED);
               compensate(order);
               throw e;
           } catch (PaymentException e) {
               inventoryService.release(order.getItems()); // Compensate
               order.setStatus(OrderStatus.PAYMENT_FAILED);
               throw e;
           }
       }
   }
   ```

2. **Database Schema:**
   ```sql
   CREATE TABLE orders (
       id BIGSERIAL PRIMARY KEY,
       order_number VARCHAR(50) UNIQUE,
       customer_id BIGINT NOT NULL,
       status VARCHAR(30) NOT NULL,
       total_amount DECIMAL(12,2),
       created_at TIMESTAMP DEFAULT NOW(),
       updated_at TIMESTAMP
   );

   CREATE TABLE order_items (
       id BIGSERIAL PRIMARY KEY,
       order_id BIGINT REFERENCES orders(id),
       product_id BIGINT,
       quantity INT,
       unit_price DECIMAL(12,2),
       subtotal DECIMAL(12,2)
   );

   CREATE INDEX idx_orders_customer ON orders(customer_id, created_at DESC);
   CREATE INDEX idx_orders_status ON orders(status) WHERE status NOT IN ('DELIVERED', 'CANCELLED');
   ```

---

### Design a Real-time Chat System

**Requirements:**
```
Functional:
- 1:1 chat and group chat
- Message delivery status (sent, delivered, read)
- Typing indicators
- Offline message delivery
- Message history

Non-functional:
- 50M DAU
- Message delivery <500ms
- 99.9% availability
- End-to-end encryption option
```

**Estimation:**
```
DAU: 50M users
Messages per user per day: 50
Daily messages: 2.5B
Peak concurrent users: 10M (20% of DAU)
Messages per second: 30,000 (average), 90,000 (peak)

Message size: 500 bytes average
Daily storage: 2.5B × 500 = 1.25 TB
```

**High-Level Design:**
```
┌────────────┐                         ┌────────────────┐
│  Client 1  │◀───WebSocket────────────│  Chat Gateway  │
└────────────┘                         │   Cluster      │
                                       └────────┬───────┘
┌────────────┐                                  │
│  Client 2  │◀───WebSocket─────────────────────┤
└────────────┘                                  │
                    ┌───────────────────────────┼───────────────────────────┐
                    ▼                           ▼                           ▼
           ┌────────────────┐          ┌────────────────┐          ┌────────────────┐
           │ Presence Svc   │          │ Message Router │          │ Push Service   │
           │    (Redis)     │          │    (Kafka)     │          │  (for offline) │
           └────────────────┘          └───────┬────────┘          └────────────────┘
                                               │
                                       ┌───────▼────────┐
                                       │ Message Store  │
                                       │  (Cassandra)   │
                                       └────────────────┘
```

**Key Components:**

1. **WebSocket Connection Management:**
   ```java
   @Component
   public class ConnectionManager {
       // userId → WebSocket session
       private final ConcurrentHashMap<Long, WebSocketSession> connections;

       // For distributed: userId → serverId mapping in Redis
       private final RedisTemplate<String, String> redis;

       public void sendToUser(Long userId, Message message) {
           WebSocketSession session = connections.get(userId);
           if (session != null && session.isOpen()) {
               session.sendMessage(new TextMessage(toJson(message)));
           } else {
               // User connected to different server
               String serverId = redis.opsForValue().get("user:server:" + userId);
               if (serverId != null) {
                   // Route through message broker
                   kafkaTemplate.send("server-" + serverId, message);
               } else {
                   // User offline - store for later
                   offlineMessageService.store(userId, message);
               }
           }
       }
   }
   ```

2. **Message Storage Schema (Cassandra):**
   ```sql
   CREATE TABLE messages (
       conversation_id UUID,
       message_id TIMEUUID,
       sender_id BIGINT,
       content TEXT,
       message_type VARCHAR,
       created_at TIMESTAMP,
       PRIMARY KEY (conversation_id, message_id)
   ) WITH CLUSTERING ORDER BY (message_id DESC);

   -- For unread messages
   CREATE TABLE unread_messages (
       user_id BIGINT,
       conversation_id UUID,
       last_read_message_id TIMEUUID,
       unread_count INT,
       PRIMARY KEY (user_id, conversation_id)
   );
   ```

3. **Delivery Status:**
   ```
   SENT → Message stored in server
   DELIVERED → Message received by recipient device
   READ → Recipient opened conversation
   ```

---

### Design a Stock Trading Platform

**Requirements:**
```
Functional:
- Real-time stock quotes
- Buy/sell orders (market, limit)
- Order matching engine
- Portfolio management
- Trade history

Non-functional:
- Latency: <10ms for order placement
- 10,000 orders per second at peak
- Strong consistency (no overselling)
- 99.99% availability
- Regulatory compliance (audit trail)
```

**Estimation:**
```
Peak orders: 10,000/second
Quotes updates: 100,000/second (thousands of stocks × updates)
Storage: 1M trades/day × 500 bytes = 500 MB/day
```

**High-Level Design:**
```
┌────────────┐                    ┌─────────────────┐
│  Traders   │───────────────────▶│   API Gateway   │
└────────────┘                    └────────┬────────┘
                                           │
      ┌────────────────────────────────────┼───────────────────────────────┐
      ▼                                    ▼                               ▼
┌───────────────┐              ┌─────────────────────┐          ┌──────────────────┐
│ Quote Service │◀─────────────│  Order Service      │─────────▶│ Portfolio Service│
│(Market Data)  │              │                     │          │                  │
└───────┬───────┘              └──────────┬──────────┘          └──────────────────┘
        │                                 │
        │                      ┌──────────▼──────────┐
        │                      │  Matching Engine    │
        │                      │  (Per Symbol)       │
        │                      └──────────┬──────────┘
        │                                 │
        │              ┌──────────────────┼──────────────────┐
        ▼              ▼                  ▼                  ▼
┌───────────────┐ ┌───────────┐ ┌─────────────────┐ ┌────────────────┐
│ Redis Cluster │ │Kafka      │ │  PostgreSQL     │ │ Time-series DB │
│ (Live Quotes) │ │(Events)   │ │  (Orders/Trades)│ │ (Price History)│
└───────────────┘ └───────────┘ └─────────────────┘ └────────────────┘
```

**Key Components:**

1. **Order Matching Engine (Price-Time Priority):**
   ```java
   public class MatchingEngine {
       // Buy orders: highest price first, then earliest time
       private final TreeMap<OrderKey, Order> buyOrders = new TreeMap<>(
           Comparator.comparing(OrderKey::getPrice).reversed()
                     .thenComparing(OrderKey::getTimestamp));

       // Sell orders: lowest price first, then earliest time
       private final TreeMap<OrderKey, Order> sellOrders = new TreeMap<>(
           Comparator.comparing(OrderKey::getPrice)
                     .thenComparing(OrderKey::getTimestamp));

       public synchronized List<Trade> processOrder(Order order) {
           List<Trade> trades = new ArrayList<>();

           if (order.getSide() == Side.BUY) {
               // Match against sell orders
               while (!sellOrders.isEmpty() && order.getRemainingQuantity() > 0) {
                   Order bestSell = sellOrders.firstEntry().getValue();
                   if (bestSell.getPrice().compareTo(order.getPrice()) <= 0) {
                       Trade trade = executeTrade(order, bestSell);
                       trades.add(trade);
                   } else {
                       break;
                   }
               }
               if (order.getRemainingQuantity() > 0 && order.getType() == LIMIT) {
                   buyOrders.put(order.getKey(), order);
               }
           }
           // Similar for SELL side
           return trades;
       }
   }
   ```

2. **Real-time Quote Distribution:**
   ```java
   @Service
   public class QuoteDistributor {
       private final SimpMessagingTemplate webSocket;
       private final RedisPublisher redisPublisher;

       @KafkaListener(topics = "market-data")
       public void onQuote(Quote quote) {
           // Update Redis for REST API access
           redisPublisher.publish("quotes:" + quote.getSymbol(), quote);

           // Push to WebSocket subscribers
           webSocket.convertAndSend("/topic/quotes/" + quote.getSymbol(), quote);
       }
   }
   ```

---

## 4. Non-Functional Requirements Checklist

### Scalability

| Question | Considerations |
|----------|----------------|
| Current load? | QPS, storage, bandwidth |
| 10x growth plan? | Horizontal vs vertical |
| Bottleneck identification? | Database, cache, network |
| Stateless services? | Enable horizontal scaling |

### Availability

| Target | Downtime/Year | Architecture |
|--------|---------------|--------------|
| 99% | 3.65 days | Single server with backup |
| 99.9% | 8.76 hours | Redundant servers, failover |
| 99.99% | 52.6 minutes | Multi-AZ, auto-failover |
| 99.999% | 5.26 minutes | Multi-region, active-active |

**Availability Tactics:**
- Redundancy at every layer
- Health checks and auto-restart
- Circuit breakers
- Graceful degradation
- Multi-region deployment

### Consistency

| Level | Description | Use Case |
|-------|-------------|----------|
| Strong | Latest write always visible | Banking, inventory |
| Eventual | Updates propagate eventually | Social media, analytics |
| Causal | Related operations ordered | Chat, collaboration |

**CAP Theorem Decision:**
```
Need strong consistency → CP (Zookeeper, etcd)
Need high availability → AP (Cassandra, DynamoDB)
```

### Latency

| Tier | Target | Approach |
|------|--------|----------|
| P50 | <100ms | Optimize happy path |
| P95 | <500ms | Handle slow dependencies |
| P99 | <2s | Circuit breaker, timeout |

**Latency Reduction Tactics:**
- Caching (reduce DB calls)
- CDN (reduce network latency)
- Connection pooling (reduce overhead)
- Async processing (reduce blocking)
- Data locality (reduce distance)

### Durability

| Level | Approach |
|-------|----------|
| Single node | Filesystem, local DB |
| Single DC | Replication, RAID |
| Multi-DC | Synchronous replication |
| Multi-region | Async replication + backup |

---

## 5. Database Selection Guide

### Decision Matrix

| Criteria | SQL (PostgreSQL) | Document (MongoDB) | Wide-Column (Cassandra) | Key-Value (Redis) | Time-Series (InfluxDB) | Graph (Neo4j) |
|----------|------------------|--------------------|-----------------------|-------------------|----------------------|---------------|
| **ACID** | Yes | Partial | No | No | No | Yes |
| **Scale** | Vertical + Read replicas | Horizontal | Horizontal | Horizontal | Horizontal | Vertical |
| **Latency** | Medium | Medium | Low | Very Low | Low | Medium |
| **Query** | Complex SQL | Flexible JSON | Simple key-based | Key lookup | Time-range | Graph traversal |
| **Schema** | Fixed | Flexible | Semi-fixed | None | Fixed | Flexible |

### When to Use What

**SQL (PostgreSQL, MySQL)**
```
Use when:
- Complex queries with JOINs
- ACID transactions required
- Relational data model
- <10TB data

Examples:
- User accounts
- Order management
- Financial transactions
- Inventory management
```

**Document (MongoDB)**
```
Use when:
- Flexible schema needed
- Nested/hierarchical data
- Rapid development
- Read-heavy workloads

Examples:
- Content management
- Product catalogs
- User profiles
- Mobile app data
```

**Wide-Column (Cassandra, ScyllaDB)**
```
Use when:
- Massive write throughput
- Time-series or log data
- Predictable query patterns
- Multi-datacenter deployment

Examples:
- IoT sensor data
- Activity logs
- Messaging history
- Analytics events
```

**Key-Value (Redis, DynamoDB)**
```
Use when:
- Simple key-based access
- Ultra-low latency required
- Caching layer
- Session storage

Examples:
- Session cache
- Rate limiting
- Leaderboards
- Real-time analytics
```

**Time-Series (InfluxDB, TimescaleDB)**
```
Use when:
- Time-stamped data
- High write throughput
- Downsampling/aggregation
- Retention policies

Examples:
- Metrics/monitoring
- Financial tick data
- IoT sensor streams
- Application logs
```

**Graph (Neo4j, Amazon Neptune)**
```
Use when:
- Complex relationships
- Multi-hop traversals
- Recommendation engines
- Network analysis

Examples:
- Social networks
- Fraud detection
- Knowledge graphs
- Route planning
```

### Polyglot Persistence Example

```
E-commerce Platform:
├── User Service         → PostgreSQL (ACID for accounts)
├── Product Catalog      → MongoDB (flexible product attributes)
├── Order Service        → PostgreSQL (transactions)
├── Search Service       → Elasticsearch (full-text search)
├── Session Management   → Redis (fast access)
├── Analytics            → ClickHouse (OLAP queries)
├── Recommendations      → Neo4j (user-product relationships)
└── Activity Feed        → Cassandra (high-volume writes)
```

---

## Quick Reference Card

### Interview Timing
```
Requirements:     5-10 min
Estimation:       3-5 min
High-Level:       10-15 min
Deep Dive:        15-20 min
Wrap-up:          5 min
```

### Magic Numbers
```
100 QPS      → Single server sufficient
1,000 QPS    → Need load balancing
10,000 QPS   → Need caching layer
100,000 QPS  → Need sharding
1,000,000 QPS → Need custom architecture
```

### Common Formulas
```
QPS = DAU × actions_per_day / 86,400
Peak QPS = Average QPS × 3
Storage = records × record_size
Servers = Peak QPS / QPS_per_server
Cache size = Hot data × record_size
```

### Always Mention
```
1. Single points of failure → Add redundancy
2. Database bottleneck → Caching + replicas
3. Hot spots → Consistent hashing
4. Data loss → Replication + backups
5. Slow queries → Indexes + denormalization
```

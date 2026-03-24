# Microservices Core Patterns

Production-ready patterns for building resilient, scalable microservices with Java and Spring Boot.

---

## 1. Circuit Breaker Pattern (Resilience4j)

### What It Is
A fault-tolerance pattern that prevents cascading failures by wrapping calls to external services. When failures exceed a threshold, the circuit "opens" and immediately returns a fallback response instead of attempting the call.

### Circuit Breaker States
```
CLOSED ──(failures exceed threshold)──> OPEN
   ^                                      │
   │                                      │
   └──(success)── HALF_OPEN <──(wait duration expires)
```

- **CLOSED**: Normal operation, requests flow through
- **OPEN**: Requests fail immediately with fallback
- **HALF_OPEN**: Limited requests allowed to test if service recovered

### When to Use
- Calling external HTTP services (payment gateways, third-party APIs)
- Database connections that may become unresponsive
- Any remote call that could hang or fail repeatedly
- Protecting your service from slow downstream dependencies

### Java/Spring Boot Implementation

**Maven Dependencies:**
```xml
<dependency>
    <groupId>io.github.resilience4j</groupId>
    <artifactId>resilience4j-spring-boot3</artifactId>
    <version>2.1.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
```

**Configuration (application.yml):**
```yaml
resilience4j:
  circuitbreaker:
    instances:
      paymentService:
        registerHealthIndicator: true
        slidingWindowSize: 10
        slidingWindowType: COUNT_BASED
        minimumNumberOfCalls: 5
        permittedNumberOfCallsInHalfOpenState: 3
        automaticTransitionFromOpenToHalfOpenEnabled: true
        waitDurationInOpenState: 30s
        failureRateThreshold: 50
        slowCallRateThreshold: 80
        slowCallDurationThreshold: 2s
        recordExceptions:
          - java.io.IOException
          - java.util.concurrent.TimeoutException
          - feign.FeignException
        ignoreExceptions:
          - com.example.BusinessException
```

**Service Implementation:**
```java
@Service
@Slf4j
public class PaymentServiceClient {

    private final PaymentFeignClient paymentClient;
    private final PaymentCacheService cacheService;

    public PaymentServiceClient(PaymentFeignClient paymentClient,
                                 PaymentCacheService cacheService) {
        this.paymentClient = paymentClient;
        this.cacheService = cacheService;
    }

    @CircuitBreaker(name = "paymentService", fallbackMethod = "processPaymentFallback")
    @Retry(name = "paymentService")
    @TimeLimiter(name = "paymentService")
    public CompletableFuture<PaymentResponse> processPayment(PaymentRequest request) {
        log.info("Processing payment for order: {}", request.getOrderId());
        return CompletableFuture.supplyAsync(() ->
            paymentClient.processPayment(request)
        );
    }

    // Fallback method - MUST have same return type + Throwable parameter
    private CompletableFuture<PaymentResponse> processPaymentFallback(
            PaymentRequest request, Throwable throwable) {

        log.warn("Circuit breaker triggered for order: {}, reason: {}",
                 request.getOrderId(), throwable.getMessage());

        // Option 1: Return cached/default response
        PaymentResponse cachedResponse = cacheService.getCachedPayment(request.getOrderId());
        if (cachedResponse != null) {
            return CompletableFuture.completedFuture(cachedResponse);
        }

        // Option 2: Queue for later processing
        queueForRetry(request);

        return CompletableFuture.completedFuture(
            PaymentResponse.builder()
                .orderId(request.getOrderId())
                .status(PaymentStatus.PENDING)
                .message("Payment queued for processing")
                .build()
        );
    }

    private void queueForRetry(PaymentRequest request) {
        // Send to dead letter queue or retry queue
    }
}
```

**Programmatic Circuit Breaker:**
```java
@Service
public class ManualCircuitBreakerService {

    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public ManualCircuitBreakerService(CircuitBreakerRegistry registry) {
        this.circuitBreakerRegistry = registry;
    }

    public PaymentResponse processWithManualCircuitBreaker(PaymentRequest request) {
        CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker("paymentService");

        // Get current state
        CircuitBreaker.State state = circuitBreaker.getState();
        log.info("Circuit breaker state: {}", state);

        // Decorate supplier with circuit breaker
        Supplier<PaymentResponse> decoratedSupplier = CircuitBreaker
            .decorateSupplier(circuitBreaker, () -> callPaymentService(request));

        // Execute with fallback
        return Try.ofSupplier(decoratedSupplier)
            .recover(throwable -> fallbackResponse(request, throwable))
            .get();
    }

    // Manually transition states (useful for testing/admin)
    public void forceOpen(String circuitBreakerName) {
        circuitBreakerRegistry.circuitBreaker(circuitBreakerName)
            .transitionToOpenState();
    }

    public void forceClose(String circuitBreakerName) {
        circuitBreakerRegistry.circuitBreaker(circuitBreakerName)
            .transitionToClosedState();
    }
}
```

**Monitoring Events:**
```java
@Component
@Slf4j
public class CircuitBreakerEventListener {

    public CircuitBreakerEventListener(CircuitBreakerRegistry registry) {
        registry.circuitBreaker("paymentService")
            .getEventPublisher()
            .onStateTransition(event ->
                log.warn("Circuit breaker '{}' state changed: {} -> {}",
                    event.getCircuitBreakerName(),
                    event.getStateTransition().getFromState(),
                    event.getStateTransition().getToState()))
            .onFailureRateExceeded(event ->
                log.error("Circuit breaker '{}' failure rate exceeded: {}%",
                    event.getCircuitBreakerName(),
                    event.getFailureRate()))
            .onSlowCallRateExceeded(event ->
                log.warn("Circuit breaker '{}' slow call rate exceeded: {}%",
                    event.getCircuitBreakerName(),
                    event.getSlowCallRate()));
    }
}
```

### Anti-Patterns to Avoid
- **Too aggressive thresholds**: Opening circuit on 1-2 failures causes unnecessary fallbacks
- **No fallback strategy**: Circuit opens but no graceful degradation
- **Ignoring all exceptions**: Should only ignore business exceptions, not infrastructure failures
- **Same circuit for different operations**: Use separate circuits for different downstream services
- **Not monitoring circuit state**: You need visibility into when circuits open

### Interview Quick Reference
> **Q: What happens when a circuit breaker opens?**
> A: All subsequent calls immediately fail with the fallback response for the configured wait duration. This prevents resource exhaustion from repeated failed calls and gives the downstream service time to recover.

> **Q: How do you choose threshold values?**
> A: Start with 50% failure rate over a 10-call sliding window. Adjust based on: normal error rate of downstream service, business criticality, and acceptable latency. Monitor and tune in production.

---

## 2. API Gateway Pattern

### What It Is
A single entry point for all client requests that handles cross-cutting concerns: routing, authentication, rate limiting, request/response transformation, and aggregation.

### When to Use
- Multiple microservices need to be exposed to external clients
- Common concerns (auth, logging, rate limiting) should be centralized
- Need to aggregate responses from multiple services
- Want to hide internal service topology from clients

### Spring Cloud Gateway Implementation

**Maven Dependencies:**
```xml
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-gateway</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-netflix-eureka-client</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis-reactive</artifactId>
</dependency>
```

**Gateway Configuration:**
```yaml
spring:
  cloud:
    gateway:
      discovery:
        locator:
          enabled: true
          lower-case-service-id: true
      routes:
        - id: order-service
          uri: lb://ORDER-SERVICE
          predicates:
            - Path=/api/v1/orders/**
            - Method=GET,POST,PUT,DELETE
          filters:
            - name: CircuitBreaker
              args:
                name: orderServiceCircuitBreaker
                fallbackUri: forward:/fallback/orders
            - name: RequestRateLimiter
              args:
                redis-rate-limiter.replenishRate: 10
                redis-rate-limiter.burstCapacity: 20
                key-resolver: "#{@userKeyResolver}"
            - name: Retry
              args:
                retries: 3
                statuses: BAD_GATEWAY,SERVICE_UNAVAILABLE
                methods: GET
                backoff:
                  firstBackoff: 100ms
                  maxBackoff: 500ms
                  factor: 2
            - RewritePath=/api/v1/orders/(?<segment>.*), /orders/${segment}
            - AddRequestHeader=X-Gateway-Source, api-gateway

        - id: payment-service
          uri: lb://PAYMENT-SERVICE
          predicates:
            - Path=/api/v1/payments/**
          filters:
            - name: CircuitBreaker
              args:
                name: paymentServiceCircuitBreaker
                fallbackUri: forward:/fallback/payments
            - RemoveRequestHeader=Cookie
            - SecureHeaders
```

**Custom Rate Limiter:**
```java
@Configuration
public class RateLimiterConfig {

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> {
            // Rate limit by user ID from JWT
            String userId = exchange.getRequest()
                .getHeaders()
                .getFirst("X-User-Id");

            if (userId != null) {
                return Mono.just(userId);
            }

            // Fallback to IP-based rate limiting
            String ip = Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                .map(InetSocketAddress::getHostString)
                .orElse("unknown");
            return Mono.just(ip);
        };
    }

    @Bean
    public KeyResolver apiKeyResolver() {
        return exchange -> {
            String apiKey = exchange.getRequest()
                .getHeaders()
                .getFirst("X-API-Key");
            return Mono.just(apiKey != null ? apiKey : "anonymous");
        };
    }
}
```

**Authentication Filter:**
```java
@Component
@Slf4j
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    private final JwtTokenValidator tokenValidator;
    private final List<String> openEndpoints = List.of(
        "/api/v1/auth/login",
        "/api/v1/auth/register",
        "/health",
        "/actuator/**"
    );

    public JwtAuthenticationFilter(JwtTokenValidator tokenValidator) {
        this.tokenValidator = tokenValidator;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();

        // Skip authentication for open endpoints
        if (isOpenEndpoint(path)) {
            return chain.filter(exchange);
        }

        // Extract and validate token
        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return onError(exchange, "Missing or invalid Authorization header",
                          HttpStatus.UNAUTHORIZED);
        }

        String token = authHeader.substring(7);

        try {
            Claims claims = tokenValidator.validateToken(token);

            // Add user info to headers for downstream services
            ServerHttpRequest modifiedRequest = request.mutate()
                .header("X-User-Id", claims.getSubject())
                .header("X-User-Roles", String.join(",", getUserRoles(claims)))
                .header("X-Correlation-Id", getOrCreateCorrelationId(request))
                .build();

            return chain.filter(exchange.mutate().request(modifiedRequest).build());

        } catch (ExpiredJwtException e) {
            return onError(exchange, "Token expired", HttpStatus.UNAUTHORIZED);
        } catch (JwtException e) {
            log.warn("Invalid JWT token: {}", e.getMessage());
            return onError(exchange, "Invalid token", HttpStatus.UNAUTHORIZED);
        }
    }

    private Mono<Void> onError(ServerWebExchange exchange, String message,
                               HttpStatus status) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String body = String.format(
            "{\"error\": \"%s\", \"status\": %d, \"timestamp\": \"%s\"}",
            message, status.value(), Instant.now()
        );

        DataBuffer buffer = response.bufferFactory()
            .wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return -100; // Run early in filter chain
    }

    private boolean isOpenEndpoint(String path) {
        return openEndpoints.stream()
            .anyMatch(pattern -> new AntPathMatcher().match(pattern, path));
    }

    private String getOrCreateCorrelationId(ServerHttpRequest request) {
        String correlationId = request.getHeaders().getFirst("X-Correlation-Id");
        return correlationId != null ? correlationId : UUID.randomUUID().toString();
    }
}
```

**Response Aggregation:**
```java
@RestController
@RequestMapping("/api/v1/aggregate")
public class AggregationController {

    private final WebClient.Builder webClientBuilder;

    @GetMapping("/order-details/{orderId}")
    public Mono<OrderDetailsAggregate> getOrderDetails(@PathVariable Long orderId) {
        Mono<Order> orderMono = webClientBuilder.build()
            .get()
            .uri("lb://ORDER-SERVICE/orders/{id}", orderId)
            .retrieve()
            .bodyToMono(Order.class);

        Mono<Customer> customerMono = orderMono.flatMap(order ->
            webClientBuilder.build()
                .get()
                .uri("lb://CUSTOMER-SERVICE/customers/{id}", order.getCustomerId())
                .retrieve()
                .bodyToMono(Customer.class)
        );

        Mono<List<Payment>> paymentsMono = webClientBuilder.build()
            .get()
            .uri("lb://PAYMENT-SERVICE/payments?orderId={orderId}", orderId)
            .retrieve()
            .bodyToFlux(Payment.class)
            .collectList();

        return Mono.zip(orderMono, customerMono, paymentsMono)
            .map(tuple -> OrderDetailsAggregate.builder()
                .order(tuple.getT1())
                .customer(tuple.getT2())
                .payments(tuple.getT3())
                .build());
    }
}
```

### Anti-Patterns to Avoid
- **Business logic in gateway**: Gateway should only handle cross-cutting concerns
- **No rate limiting**: Allows denial of service attacks
- **Synchronous aggregation**: Use reactive patterns to avoid blocking
- **Single point of failure**: Deploy multiple gateway instances behind a load balancer
- **Tight coupling to services**: Use service discovery, not hardcoded URLs

---

## 3. Service Discovery Pattern

### What It Is
A mechanism for services to dynamically register themselves and discover other services without hardcoded network locations. Essential for containerized/cloud environments where IPs change.

### When to Use
- Services scale up/down dynamically
- Deploying in containers or cloud environments
- Need to avoid hardcoded service URLs
- Implementing load balancing across service instances

### Eureka Server Implementation

**Eureka Server Application:**
```java
@SpringBootApplication
@EnableEurekaServer
public class ServiceRegistryApplication {
    public static void main(String[] args) {
        SpringApplication.run(ServiceRegistryApplication.class, args);
    }
}
```

**Eureka Server Configuration:**
```yaml
server:
  port: 8761

eureka:
  instance:
    hostname: localhost
  client:
    registerWithEureka: false
    fetchRegistry: false
    serviceUrl:
      defaultZone: http://${eureka.instance.hostname}:${server.port}/eureka/
  server:
    enableSelfPreservation: true
    renewalPercentThreshold: 0.85
    evictionIntervalTimerInMs: 60000
```

**Client Service Registration:**
```yaml
spring:
  application:
    name: order-service

eureka:
  client:
    serviceUrl:
      defaultZone: http://eureka-server:8761/eureka/
    registryFetchIntervalSeconds: 5
    instanceInfoReplicationIntervalSeconds: 10
  instance:
    preferIpAddress: true
    leaseRenewalIntervalInSeconds: 10
    leaseExpirationDurationInSeconds: 30
    metadataMap:
      instanceId: ${spring.application.name}:${random.value}
      version: ${app.version:1.0.0}
    health-check-url-path: /actuator/health
    status-page-url-path: /actuator/info
```

**Service Discovery Client:**
```java
@Service
@Slf4j
public class ServiceDiscoveryClient {

    private final DiscoveryClient discoveryClient;
    private final LoadBalancerClient loadBalancer;

    public ServiceDiscoveryClient(DiscoveryClient discoveryClient,
                                   LoadBalancerClient loadBalancer) {
        this.discoveryClient = discoveryClient;
        this.loadBalancer = loadBalancer;
    }

    // Get all instances of a service
    public List<ServiceInstance> getServiceInstances(String serviceId) {
        List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
        log.info("Found {} instances of {}", instances.size(), serviceId);

        instances.forEach(instance ->
            log.debug("Instance: {} at {}:{}",
                instance.getInstanceId(),
                instance.getHost(),
                instance.getPort())
        );

        return instances;
    }

    // Get a load-balanced instance
    public URI getServiceUri(String serviceId) {
        ServiceInstance instance = loadBalancer.choose(serviceId);
        if (instance == null) {
            throw new ServiceUnavailableException(
                "No instances available for service: " + serviceId);
        }
        return instance.getUri();
    }

    // Check service health
    public boolean isServiceAvailable(String serviceId) {
        return !discoveryClient.getInstances(serviceId).isEmpty();
    }
}
```

**Load-Balanced RestTemplate:**
```java
@Configuration
public class RestTemplateConfig {

    @Bean
    @LoadBalanced
    public RestTemplate restTemplate() {
        return new RestTemplateBuilder()
            .setConnectTimeout(Duration.ofSeconds(5))
            .setReadTimeout(Duration.ofSeconds(10))
            .build();
    }
}

@Service
public class OrderClient {

    private final RestTemplate restTemplate;

    public OrderClient(@LoadBalanced RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public Order getOrder(Long orderId) {
        // Uses service name instead of hostname - load balancer resolves it
        return restTemplate.getForObject(
            "http://ORDER-SERVICE/orders/{id}",
            Order.class,
            orderId
        );
    }
}
```

**Load-Balanced WebClient:**
```java
@Configuration
public class WebClientConfig {

    @Bean
    @LoadBalanced
    public WebClient.Builder webClientBuilder() {
        return WebClient.builder()
            .filter(ExchangeFilterFunctions.statusError())
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
    }
}

@Service
public class ReactiveOrderClient {

    private final WebClient.Builder webClientBuilder;

    public Mono<Order> getOrder(Long orderId) {
        return webClientBuilder.build()
            .get()
            .uri("lb://ORDER-SERVICE/orders/{id}", orderId)
            .retrieve()
            .onStatus(HttpStatusCode::is4xxClientError, response ->
                Mono.error(new OrderNotFoundException(orderId)))
            .bodyToMono(Order.class)
            .timeout(Duration.ofSeconds(5))
            .retryWhen(Retry.backoff(3, Duration.ofMillis(500)));
    }
}
```

### Anti-Patterns to Avoid
- **Hardcoded URLs**: Defeats the purpose of service discovery
- **Not handling service unavailability**: Always have fallback behavior
- **Ignoring health checks**: Unhealthy instances should be removed from registry
- **Long lease durations**: Stale entries stay in registry too long

---

## 4. CQRS (Command Query Responsibility Segregation)

### What It Is
Separates read (Query) and write (Command) operations into different models. The write model handles commands and domain logic, while the read model is optimized for queries.

### When to Use
- Complex domains with different read/write patterns
- High read-to-write ratio (many more reads than writes)
- Need different data models for writing vs reading
- Want to scale reads and writes independently
- Implementing event sourcing

### When NOT to Use
- Simple CRUD applications
- Low traffic systems
- When eventual consistency is not acceptable

### Java Implementation

**Command Side:**
```java
// Command
@Data
@Builder
public class CreateOrderCommand {
    @NotNull
    private Long customerId;
    @NotEmpty
    private List<OrderItemCommand> items;
    private String shippingAddress;
}

// Command Handler
@Service
@Transactional
@Slf4j
public class OrderCommandHandler {

    private final OrderRepository orderRepository;
    private final EventPublisher eventPublisher;
    private final OrderValidator validator;

    public OrderCommandHandler(OrderRepository orderRepository,
                                EventPublisher eventPublisher,
                                OrderValidator validator) {
        this.orderRepository = orderRepository;
        this.eventPublisher = eventPublisher;
        this.validator = validator;
    }

    public Long handle(CreateOrderCommand command) {
        // Validate business rules
        validator.validateCreateOrder(command);

        // Create aggregate
        Order order = Order.create(
            command.getCustomerId(),
            command.getItems(),
            command.getShippingAddress()
        );

        // Persist write model
        Order savedOrder = orderRepository.save(order);

        // Publish domain event for read model update
        eventPublisher.publish(new OrderCreatedEvent(
            savedOrder.getId(),
            savedOrder.getCustomerId(),
            savedOrder.getTotalAmount(),
            savedOrder.getStatus(),
            savedOrder.getCreatedAt()
        ));

        log.info("Order created: {}", savedOrder.getId());
        return savedOrder.getId();
    }

    public void handle(UpdateOrderStatusCommand command) {
        Order order = orderRepository.findById(command.getOrderId())
            .orElseThrow(() -> new OrderNotFoundException(command.getOrderId()));

        OrderStatus oldStatus = order.getStatus();
        order.updateStatus(command.getNewStatus());
        orderRepository.save(order);

        eventPublisher.publish(new OrderStatusChangedEvent(
            order.getId(),
            oldStatus,
            command.getNewStatus(),
            Instant.now()
        ));
    }
}
```

**Query Side:**
```java
// Read Model (Denormalized for fast queries)
@Entity
@Table(name = "order_read_model")
@Data
public class OrderReadModel {

    @Id
    private Long orderId;

    private Long customerId;
    private String customerName;    // Denormalized
    private String customerEmail;   // Denormalized

    private BigDecimal totalAmount;
    private String status;
    private Integer itemCount;

    @Column(columnDefinition = "JSON")
    private String itemsSummary;    // JSON for fast retrieval

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

// Query Handler
@Service
@Transactional(readOnly = true)
public class OrderQueryHandler {

    private final OrderReadModelRepository readModelRepository;

    public OrderQueryHandler(OrderReadModelRepository readModelRepository) {
        this.readModelRepository = readModelRepository;
    }

    public OrderDto findById(Long orderId) {
        return readModelRepository.findById(orderId)
            .map(this::toDto)
            .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    public Page<OrderSummaryDto> findByCustomer(Long customerId, Pageable pageable) {
        return readModelRepository
            .findByCustomerIdOrderByCreatedAtDesc(customerId, pageable)
            .map(this::toSummaryDto);
    }

    public List<OrderSummaryDto> findPendingOrders() {
        return readModelRepository
            .findByStatusOrderByCreatedAtAsc("PENDING")
            .stream()
            .map(this::toSummaryDto)
            .collect(Collectors.toList());
    }

    // Complex query - easy with denormalized read model
    public DashboardStats getDashboardStats(Long customerId) {
        return readModelRepository.getDashboardStats(customerId);
    }
}

// Repository with custom queries optimized for reads
@Repository
public interface OrderReadModelRepository extends JpaRepository<OrderReadModel, Long> {

    Page<OrderReadModel> findByCustomerIdOrderByCreatedAtDesc(
        Long customerId, Pageable pageable);

    List<OrderReadModel> findByStatusOrderByCreatedAtAsc(String status);

    @Query("""
        SELECT new com.example.DashboardStats(
            COUNT(o),
            SUM(o.totalAmount),
            AVG(o.totalAmount)
        )
        FROM OrderReadModel o
        WHERE o.customerId = :customerId
        AND o.createdAt > :since
        """)
    DashboardStats getDashboardStats(@Param("customerId") Long customerId,
                                      @Param("since") LocalDateTime since);
}
```

**Event Handler (Synchronizing Read Model):**
```java
@Component
@Slf4j
public class OrderReadModelProjector {

    private final OrderReadModelRepository readModelRepository;
    private final CustomerClient customerClient;

    @EventListener
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(OrderCreatedEvent event) {
        log.info("Projecting OrderCreatedEvent for order: {}", event.getOrderId());

        // Fetch denormalized data
        CustomerDto customer = customerClient.getCustomer(event.getCustomerId());

        OrderReadModel readModel = new OrderReadModel();
        readModel.setOrderId(event.getOrderId());
        readModel.setCustomerId(event.getCustomerId());
        readModel.setCustomerName(customer.getName());
        readModel.setCustomerEmail(customer.getEmail());
        readModel.setTotalAmount(event.getTotalAmount());
        readModel.setStatus(event.getStatus().name());
        readModel.setCreatedAt(event.getCreatedAt());
        readModel.setUpdatedAt(event.getCreatedAt());

        readModelRepository.save(readModel);
    }

    @EventListener
    @Async
    public void on(OrderStatusChangedEvent event) {
        readModelRepository.findById(event.getOrderId())
            .ifPresent(readModel -> {
                readModel.setStatus(event.getNewStatus().name());
                readModel.setUpdatedAt(LocalDateTime.now());
                readModelRepository.save(readModel);
            });
    }
}
```

### Anti-Patterns to Avoid
- **Using CQRS for simple CRUD**: Adds unnecessary complexity
- **Expecting immediate consistency**: Read model updates are eventually consistent
- **Sharing models between read and write**: Defeats the purpose
- **Not handling projection failures**: Need retry/recovery mechanisms

### Interview Quick Reference
> **Q: When would you NOT use CQRS?**
> A: Simple CRUD apps, systems requiring immediate consistency, small teams/projects where the complexity isn't justified, or when read and write patterns are similar.

---

## 5. Event-Driven Architecture

### What It Is
Services communicate through events rather than direct calls. Producers publish events to a message broker; consumers subscribe and react independently.

### When to Use
- Loose coupling between services
- Asynchronous processing requirements
- Need to handle spikes in traffic
- Multiple consumers need the same data
- Audit trail / event sourcing requirements

### Kafka Producer Implementation

```java
@Configuration
public class KafkaProducerConfig {

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Bean
    public ProducerFactory<String, Object> producerFactory() {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.RETRIES_CONFIG, 3);
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        config.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
        return new DefaultKafkaProducerFactory<>(config);
    }

    @Bean
    public KafkaTemplate<String, Object> kafkaTemplate() {
        return new KafkaTemplate<>(producerFactory());
    }
}

@Service
@Slf4j
public class OrderEventPublisher {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    private static final String ORDER_EVENTS_TOPIC = "order-events";

    public OrderEventPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishOrderCreated(OrderCreatedEvent event) {
        String key = String.valueOf(event.getOrderId()); // Partition by order ID

        ProducerRecord<String, Object> record = new ProducerRecord<>(
            ORDER_EVENTS_TOPIC,
            null,                           // partition (null = use key)
            System.currentTimeMillis(),     // timestamp
            key,
            event,
            createHeaders(event)
        );

        kafkaTemplate.send(record)
            .whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish OrderCreatedEvent: {}",
                             event.getOrderId(), ex);
                    // Handle failure - could save to outbox for retry
                    handlePublishFailure(event, ex);
                } else {
                    log.info("Published OrderCreatedEvent: {} to partition {} offset {}",
                            event.getOrderId(),
                            result.getRecordMetadata().partition(),
                            result.getRecordMetadata().offset());
                }
            });
    }

    private Iterable<Header> createHeaders(Object event) {
        List<Header> headers = new ArrayList<>();
        headers.add(new RecordHeader("eventType", event.getClass().getSimpleName().getBytes()));
        headers.add(new RecordHeader("correlationId", UUID.randomUUID().toString().getBytes()));
        headers.add(new RecordHeader("timestamp", Instant.now().toString().getBytes()));
        return headers;
    }
}
```

**Event Schema:**
```java
@Data
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrderCreatedEvent {

    private String eventId;
    private String eventType;
    private Instant eventTimestamp;
    private Long orderId;
    private Long customerId;
    private BigDecimal totalAmount;
    private OrderStatus status;
    private List<OrderItemEvent> items;
    private Integer version;

    public static OrderCreatedEvent create(Order order) {
        return OrderCreatedEvent.builder()
            .eventId(UUID.randomUUID().toString())
            .eventType("ORDER_CREATED")
            .eventTimestamp(Instant.now())
            .orderId(order.getId())
            .customerId(order.getCustomerId())
            .totalAmount(order.getTotalAmount())
            .status(order.getStatus())
            .items(order.getItems().stream()
                .map(OrderItemEvent::from)
                .collect(Collectors.toList()))
            .version(1)
            .build();
    }
}
```

**Kafka Consumer Implementation:**
```java
@Configuration
@EnableKafka
public class KafkaConsumerConfig {

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id}")
    private String groupId;

    @Bean
    public ConsumerFactory<String, Object> consumerFactory() {
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JsonDeserializer.class);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(JsonDeserializer.TRUSTED_PACKAGES, "com.example.events");
        return new DefaultKafkaConsumerFactory<>(config);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, Object> kafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, Object> factory =
            new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory());
        factory.setConcurrency(3); // Number of consumer threads
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
        factory.setCommonErrorHandler(new DefaultErrorHandler(
            new DeadLetterPublishingRecoverer(kafkaTemplate()),
            new FixedBackOff(1000L, 3L) // Retry 3 times with 1 second delay
        ));
        return factory;
    }
}

@Component
@Slf4j
public class OrderEventConsumer {

    private final InventoryService inventoryService;
    private final IdempotencyService idempotencyService;

    @KafkaListener(
        topics = "order-events",
        groupId = "inventory-service",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void handleOrderEvent(
            @Payload OrderCreatedEvent event,
            @Header(KafkaHeaders.RECEIVED_KEY) String key,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset,
            Acknowledgment acknowledgment) {

        String eventId = event.getEventId();
        log.info("Received OrderCreatedEvent: {} from partition {} offset {}",
                eventId, partition, offset);

        try {
            // Idempotency check
            if (idempotencyService.isProcessed(eventId)) {
                log.info("Event {} already processed, skipping", eventId);
                acknowledgment.acknowledge();
                return;
            }

            // Process event
            inventoryService.reserveInventory(event);

            // Mark as processed
            idempotencyService.markProcessed(eventId);

            // Manual acknowledgment
            acknowledgment.acknowledge();
            log.info("Successfully processed event: {}", eventId);

        } catch (RetryableException e) {
            log.warn("Retryable error processing event: {}", eventId, e);
            throw e; // Will be retried by error handler

        } catch (Exception e) {
            log.error("Non-retryable error processing event: {}", eventId, e);
            // Send to dead letter topic
            acknowledgment.acknowledge(); // Ack to prevent reprocessing
        }
    }
}
```

**Dead Letter Queue Handler:**
```java
@Component
@Slf4j
public class DeadLetterQueueHandler {

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final AlertService alertService;

    @KafkaListener(
        topics = "order-events.DLT",
        groupId = "dlq-handler"
    )
    public void handleDeadLetter(
            ConsumerRecord<String, Object> record,
            @Header(KafkaHeaders.DLT_EXCEPTION_MESSAGE) String exceptionMessage,
            @Header(KafkaHeaders.DLT_ORIGINAL_TOPIC) String originalTopic) {

        log.error("Dead letter received from topic: {}, key: {}, error: {}",
                originalTopic, record.key(), exceptionMessage);

        // Alert operations team
        alertService.sendAlert(Alert.builder()
            .severity(Severity.HIGH)
            .title("Dead Letter Queue Event")
            .message(String.format("Event from %s failed: %s",
                    originalTopic, exceptionMessage))
            .metadata(Map.of(
                "key", record.key(),
                "topic", originalTopic,
                "timestamp", record.timestamp()
            ))
            .build());

        // Could also save to database for manual review/replay
    }
}
```

### Anti-Patterns to Avoid
- **Not handling failures**: Events can fail; need retry and DLQ strategies
- **Not ensuring idempotency**: Consumers may receive duplicates
- **Synchronous event publishing**: Publish should be fire-and-forget
- **Large event payloads**: Events should contain IDs, not full objects
- **No schema evolution strategy**: Use Avro/Protobuf with schema registry

---

## 6. Outbox Pattern

### What It Is
Ensures reliable event publishing by writing events to an "outbox" table in the same transaction as the business data. A separate process reads and publishes events to the message broker.

### When to Use
- Need guaranteed event delivery
- Cannot afford to lose events due to broker unavailability
- Require transactional consistency between data and events

### Implementation

```java
// Outbox Entity
@Entity
@Table(name = "outbox_events")
@Data
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String aggregateType;

    @Column(nullable = false)
    private String aggregateId;

    @Column(nullable = false)
    private String eventType;

    @Column(columnDefinition = "JSON", nullable = false)
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private OutboxStatus status;

    private Instant processedAt;
    private Integer retryCount;
    private String lastError;
}

public enum OutboxStatus {
    PENDING, PROCESSING, SENT, FAILED
}

// Service that writes to outbox
@Service
@Transactional
public class OrderService {

    private final OrderRepository orderRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public Order createOrder(CreateOrderRequest request) {
        // Create and save order
        Order order = Order.create(request);
        Order savedOrder = orderRepository.save(order);

        // Write event to outbox in same transaction
        OrderCreatedEvent event = OrderCreatedEvent.from(savedOrder);
        OutboxEvent outboxEvent = OutboxEvent.builder()
            .aggregateType("Order")
            .aggregateId(String.valueOf(savedOrder.getId()))
            .eventType("OrderCreated")
            .payload(objectMapper.writeValueAsString(event))
            .createdAt(Instant.now())
            .status(OutboxStatus.PENDING)
            .retryCount(0)
            .build();

        outboxRepository.save(outboxEvent);

        return savedOrder;
    }
}

// Outbox Processor (Scheduled Job)
@Component
@Slf4j
public class OutboxProcessor {

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Scheduled(fixedDelay = 1000) // Run every second
    @Transactional
    public void processOutbox() {
        List<OutboxEvent> pendingEvents = outboxRepository
            .findByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING, PageRequest.of(0, 100));

        for (OutboxEvent event : pendingEvents) {
            try {
                event.setStatus(OutboxStatus.PROCESSING);
                outboxRepository.save(event);

                // Publish to Kafka
                String topic = "order-events";
                kafkaTemplate.send(topic, event.getAggregateId(), event.getPayload())
                    .get(5, TimeUnit.SECONDS); // Wait for acknowledgment

                event.setStatus(OutboxStatus.SENT);
                event.setProcessedAt(Instant.now());
                outboxRepository.save(event);

                log.info("Published outbox event: {} for aggregate: {}",
                        event.getId(), event.getAggregateId());

            } catch (Exception e) {
                log.error("Failed to publish outbox event: {}", event.getId(), e);
                event.setStatus(OutboxStatus.PENDING);
                event.setRetryCount(event.getRetryCount() + 1);
                event.setLastError(e.getMessage());

                if (event.getRetryCount() >= 5) {
                    event.setStatus(OutboxStatus.FAILED);
                    // Alert operations
                }
                outboxRepository.save(event);
            }
        }
    }
}
```

### Anti-Patterns to Avoid
- **Publishing events before commit**: Event sent but transaction rolled back
- **No retry mechanism**: Events stuck forever on failure
- **Not cleaning up processed events**: Outbox table grows unbounded

---

## 7. Distributed Tracing

### What It Is
Tracks requests as they flow through multiple services, providing visibility into the full request lifecycle and helping identify performance bottlenecks.

### Implementation with Micrometer Tracing

**Dependencies:**
```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-tracing-bridge-brave</artifactId>
</dependency>
<dependency>
    <groupId>io.zipkin.reporter2</groupId>
    <artifactId>zipkin-reporter-brave</artifactId>
</dependency>
```

**Configuration:**
```yaml
management:
  tracing:
    sampling:
      probability: 1.0  # Sample 100% in dev, lower in prod
  zipkin:
    tracing:
      endpoint: http://zipkin:9411/api/v2/spans

logging:
  pattern:
    level: "%5p [${spring.application.name:},%X{traceId:-},%X{spanId:-}]"
```

**Custom Span Creation:**
```java
@Service
@Slf4j
public class PaymentService {

    private final Tracer tracer;
    private final PaymentGateway paymentGateway;

    public PaymentResult processPayment(PaymentRequest request) {
        Span span = tracer.nextSpan().name("process-payment").start();

        try (Tracer.SpanInScope ws = tracer.withSpan(span)) {
            span.tag("orderId", String.valueOf(request.getOrderId()));
            span.tag("amount", request.getAmount().toString());
            span.tag("currency", request.getCurrency());

            log.info("Processing payment for order: {}", request.getOrderId());

            // Create child span for external call
            Span gatewaySpan = tracer.nextSpan().name("payment-gateway-call").start();
            try (Tracer.SpanInScope gws = tracer.withSpan(gatewaySpan)) {
                gatewaySpan.tag("gateway", "stripe");
                PaymentResult result = paymentGateway.charge(request);
                gatewaySpan.tag("transactionId", result.getTransactionId());
                return result;
            } finally {
                gatewaySpan.end();
            }

        } catch (Exception e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }
}
```

**Propagating Trace Context in Kafka:**
```java
@Component
public class TracingKafkaProducerInterceptor implements ProducerInterceptor<String, Object> {

    private final Tracer tracer;

    @Override
    public ProducerRecord<String, Object> onSend(ProducerRecord<String, Object> record) {
        Span currentSpan = tracer.currentSpan();
        if (currentSpan != null) {
            TraceContext context = currentSpan.context();
            record.headers().add("traceId", context.traceId().getBytes());
            record.headers().add("spanId", context.spanId().getBytes());
        }
        return record;
    }
}
```

---

## 8. Bulkhead Pattern

### What It Is
Isolates different parts of a system to prevent a failure in one part from cascading to others. Named after ship compartments that prevent flooding from spreading.

### Implementation with Resilience4j

```java
@Configuration
public class BulkheadConfig {

    @Bean
    public BulkheadRegistry bulkheadRegistry() {
        BulkheadConfig paymentConfig = BulkheadConfig.custom()
            .maxConcurrentCalls(10)
            .maxWaitDuration(Duration.ofMillis(500))
            .build();

        BulkheadConfig inventoryConfig = BulkheadConfig.custom()
            .maxConcurrentCalls(20)
            .maxWaitDuration(Duration.ofMillis(100))
            .build();

        return BulkheadRegistry.of(Map.of(
            "paymentService", paymentConfig,
            "inventoryService", inventoryConfig
        ));
    }
}

@Service
public class OrderProcessingService {

    @Bulkhead(name = "paymentService", fallbackMethod = "paymentFallback")
    public PaymentResult processPayment(PaymentRequest request) {
        return paymentClient.charge(request);
    }

    @Bulkhead(name = "inventoryService", type = Bulkhead.Type.THREADPOOL)
    public CompletableFuture<InventoryResult> checkInventory(Long productId) {
        return CompletableFuture.supplyAsync(() ->
            inventoryClient.check(productId)
        );
    }

    private PaymentResult paymentFallback(PaymentRequest request, BulkheadFullException ex) {
        log.warn("Payment bulkhead full, queueing request");
        return PaymentResult.queued(request.getOrderId());
    }
}
```

**Thread Pool Bulkhead Configuration:**
```yaml
resilience4j:
  thread-pool-bulkhead:
    instances:
      inventoryService:
        maxThreadPoolSize: 10
        coreThreadPoolSize: 5
        queueCapacity: 100
        keepAliveDuration: 20ms
```

### Anti-Patterns to Avoid
- **Shared thread pools**: Defeats isolation purpose
- **Too small bulkheads**: Unnecessary rejections during normal load
- **No monitoring**: Need visibility into bulkhead utilization

---

## 9. Service Mesh Basics

### What It Is
Infrastructure layer that handles service-to-service communication, providing features like traffic management, security, and observability without changing application code.

### Key Concepts

**Sidecar Proxy (Envoy):**
- Deployed alongside each service instance
- Intercepts all network traffic
- Handles load balancing, retries, circuit breaking
- Collects metrics and traces

**Control Plane (Istio/Linkerd):**
- Manages and configures proxies
- Handles service discovery
- Manages certificates for mTLS
- Defines traffic policies

**Istio VirtualService Example:**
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
            x-canary:
              exact: "true"
      route:
        - destination:
            host: order-service
            subset: v2
    - route:
        - destination:
            host: order-service
            subset: v1
          weight: 90
        - destination:
            host: order-service
            subset: v2
          weight: 10
```

**DestinationRule for Circuit Breaking:**
```yaml
apiVersion: networking.istio.io/v1beta1
kind: DestinationRule
metadata:
  name: order-service
spec:
  host: order-service
  trafficPolicy:
    connectionPool:
      tcp:
        maxConnections: 100
      http:
        h2UpgradePolicy: UPGRADE
        http1MaxPendingRequests: 100
        http2MaxRequests: 1000
    outlierDetection:
      consecutive5xxErrors: 5
      interval: 30s
      baseEjectionTime: 30s
      maxEjectionPercent: 50
```

---

## 10. Health Checks and Readiness Probes

### What It Is
Endpoints that indicate whether a service is healthy (liveness) and ready to accept traffic (readiness).

### Spring Boot Actuator Implementation

**Configuration:**
```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus
  endpoint:
    health:
      show-details: always
      show-components: always
      probes:
        enabled: true
  health:
    livenessState:
      enabled: true
    readinessState:
      enabled: true
```

**Custom Health Indicators:**
```java
@Component
public class DatabaseHealthIndicator implements HealthIndicator {

    private final DataSource dataSource;

    @Override
    public Health health() {
        try (Connection conn = dataSource.getConnection()) {
            if (conn.isValid(2)) {
                return Health.up()
                    .withDetail("database", "Available")
                    .withDetail("validationQuery", "SELECT 1")
                    .build();
            }
        } catch (SQLException e) {
            return Health.down()
                .withDetail("database", "Unavailable")
                .withException(e)
                .build();
        }
        return Health.down().build();
    }
}

@Component
public class KafkaHealthIndicator implements HealthIndicator {

    private final KafkaAdmin kafkaAdmin;

    @Override
    public Health health() {
        try {
            Map<String, Object> configs = kafkaAdmin.getConfigurationProperties();
            // Check if we can describe cluster
            return Health.up()
                .withDetail("kafka", "Connected")
                .withDetail("bootstrapServers", configs.get("bootstrap.servers"))
                .build();
        } catch (Exception e) {
            return Health.down()
                .withDetail("kafka", "Disconnected")
                .withException(e)
                .build();
        }
    }
}
```

**Readiness State Management:**
```java
@Component
public class ApplicationReadiness {

    private final ApplicationEventPublisher eventPublisher;
    private volatile boolean ready = false;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        // Perform startup checks
        if (checkExternalDependencies()) {
            ready = true;
            eventPublisher.publishEvent(
                AvailabilityChangeEvent.publish(this, ReadinessState.ACCEPTING_TRAFFIC)
            );
        }
    }

    public void setUnready(String reason) {
        ready = false;
        eventPublisher.publishEvent(
            AvailabilityChangeEvent.publish(this, ReadinessState.REFUSING_TRAFFIC)
        );
    }
}
```

**Kubernetes Probes Configuration:**
```yaml
apiVersion: v1
kind: Pod
spec:
  containers:
    - name: order-service
      livenessProbe:
        httpGet:
          path: /actuator/health/liveness
          port: 8080
        initialDelaySeconds: 30
        periodSeconds: 10
        failureThreshold: 3
      readinessProbe:
        httpGet:
          path: /actuator/health/readiness
          port: 8080
        initialDelaySeconds: 10
        periodSeconds: 5
        failureThreshold: 3
      startupProbe:
        httpGet:
          path: /actuator/health
          port: 8080
        initialDelaySeconds: 0
        periodSeconds: 10
        failureThreshold: 30
```

### Anti-Patterns to Avoid
- **Heavy health checks**: Should be fast; don't do complex queries
- **No graceful shutdown**: Mark unready before stopping
- **Same endpoint for liveness and readiness**: They serve different purposes
- **Not checking critical dependencies**: Readiness should verify downstream services

---

## Interview Quick Reference Summary

| Pattern | One-Liner | When to Use |
|---------|-----------|-------------|
| Circuit Breaker | Fail fast when downstream is unhealthy | External service calls |
| API Gateway | Single entry point for clients | Multiple microservices |
| Service Discovery | Dynamic service location | Container/cloud environments |
| CQRS | Separate read/write models | High read:write ratio, complex domains |
| Event-Driven | Async communication via events | Loose coupling, spike handling |
| Outbox | Reliable event publishing | Can't lose events |
| Distributed Tracing | Track requests across services | Debugging, performance |
| Bulkhead | Isolate failures | Multiple dependencies |
| Service Mesh | Infrastructure-level resilience | Large-scale microservices |
| Health Checks | Service availability status | Kubernetes, load balancers |

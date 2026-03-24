# Real-Time System Patterns

Comprehensive guide for building real-time communication systems with Spring Boot, covering WebSocket, SSE, event streaming, and notification architectures.

---

## 1. WebSocket with Spring Boot

WebSocket provides full-duplex communication channels over a single TCP connection, ideal for real-time bidirectional communication.

### 1.1 STOMP over WebSocket Configuration

STOMP (Simple Text Oriented Messaging Protocol) provides a higher-level protocol on top of WebSocket.

```java
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // Enable simple in-memory message broker
        // /topic for broadcast, /queue for point-to-point
        config.enableSimpleBroker("/topic", "/queue");

        // Prefix for messages FROM client TO server
        config.setApplicationDestinationPrefixes("/app");

        // Prefix for user-specific messages
        config.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOrigins("https://example.com")
                .withSockJS(); // Fallback for browsers without WebSocket
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration
            .setMessageSizeLimit(128 * 1024)     // 128KB max message size
            .setSendBufferSizeLimit(512 * 1024)  // 512KB send buffer
            .setSendTimeLimit(20000);            // 20 seconds send timeout
    }
}
```

### 1.2 External Message Broker (Redis/RabbitMQ)

For production with multiple server instances, use an external broker:

```java
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketBrokerConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // Use RabbitMQ as external broker
        config.enableStompBrokerRelay("/topic", "/queue")
              .setRelayHost("rabbitmq.example.com")
              .setRelayPort(61613)
              .setClientLogin("guest")
              .setClientPasscode("guest")
              .setSystemLogin("guest")
              .setSystemPasscode("guest")
              .setSystemHeartbeatSendInterval(10000)
              .setSystemHeartbeatReceiveInterval(10000);

        config.setApplicationDestinationPrefixes("/app");
        config.setUserDestinationPrefix("/user");
    }
}
```

### 1.3 WebSocket Authentication

```java
@Configuration
public class WebSocketSecurityConfig implements WebSocketMessageBrokerConfigurer {

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor =
                    MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

                if (StompCommand.CONNECT.equals(accessor.getCommand())) {
                    String token = accessor.getFirstNativeHeader("Authorization");

                    if (token != null && token.startsWith("Bearer ")) {
                        String jwt = token.substring(7);
                        Authentication auth = jwtTokenProvider.getAuthentication(jwt);
                        accessor.setUser(auth);
                    } else {
                        throw new AuthenticationException("Missing or invalid token");
                    }
                }
                return message;
            }
        });
    }
}
```

### 1.4 Heartbeat and Reconnection

```java
@Component
@Slf4j
public class WebSocketEventListener {

    @EventListener
    public void handleWebSocketConnectListener(SessionConnectedEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = headers.getSessionId();
        String username = headers.getUser() != null ? headers.getUser().getName() : "anonymous";

        log.info("WebSocket connected: sessionId={}, user={}", sessionId, username);
    }

    @EventListener
    public void handleWebSocketDisconnectListener(SessionDisconnectEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = headers.getSessionId();

        log.info("WebSocket disconnected: sessionId={}", sessionId);
    }
}
```

**Client-side reconnection (JavaScript):**

```javascript
class WebSocketClient {
    constructor(url) {
        this.url = url;
        this.stompClient = null;
        this.reconnectAttempts = 0;
        this.maxReconnectAttempts = 10;
        this.reconnectDelay = 1000;
    }

    connect() {
        const socket = new SockJS(this.url);
        this.stompClient = Stomp.over(socket);

        // Configure heartbeat (client sends every 10s, expects from server every 10s)
        this.stompClient.heartbeat.outgoing = 10000;
        this.stompClient.heartbeat.incoming = 10000;

        this.stompClient.connect(
            { Authorization: `Bearer ${this.getToken()}` },
            this.onConnected.bind(this),
            this.onError.bind(this)
        );
    }

    onConnected(frame) {
        console.log('Connected:', frame);
        this.reconnectAttempts = 0;
        this.subscribeToTopics();
    }

    onError(error) {
        console.error('WebSocket error:', error);
        this.scheduleReconnect();
    }

    scheduleReconnect() {
        if (this.reconnectAttempts < this.maxReconnectAttempts) {
            this.reconnectAttempts++;
            const delay = this.reconnectDelay * Math.pow(2, this.reconnectAttempts - 1);
            console.log(`Reconnecting in ${delay}ms (attempt ${this.reconnectAttempts})`);

            setTimeout(() => this.connect(), delay);
        } else {
            console.error('Max reconnection attempts reached');
        }
    }
}
```

### 1.5 Full Chat System Example

```java
// --- DTOs ---
@Data
@Builder
public class ChatMessage {
    private String id;
    private String roomId;
    private String senderId;
    private String senderName;
    private String content;
    private MessageType type;
    private LocalDateTime timestamp;

    public enum MessageType {
        CHAT, JOIN, LEAVE, TYPING
    }
}

@Data
public class ChatRoom {
    private String id;
    private String name;
    private Set<String> participants = new HashSet<>();
    private LocalDateTime createdAt;
}

// --- Controller ---
@Controller
@RequiredArgsConstructor
@Slf4j
public class ChatController {

    private final SimpMessagingTemplate messagingTemplate;
    private final ChatService chatService;
    private final PresenceService presenceService;

    @MessageMapping("/chat.send")
    public void sendMessage(@Payload ChatMessage message, Principal principal) {
        message.setSenderId(principal.getName());
        message.setTimestamp(LocalDateTime.now());
        message.setId(UUID.randomUUID().toString());

        // Persist message
        chatService.saveMessage(message);

        // Broadcast to room subscribers
        messagingTemplate.convertAndSend(
            "/topic/room." + message.getRoomId(),
            message
        );

        log.info("Message sent: roomId={}, sender={}",
                 message.getRoomId(), message.getSenderId());
    }

    @MessageMapping("/chat.join")
    public void joinRoom(@Payload JoinRequest request, Principal principal) {
        String userId = principal.getName();
        String roomId = request.getRoomId();

        chatService.addUserToRoom(roomId, userId);
        presenceService.setUserOnline(userId, roomId);

        ChatMessage joinMessage = ChatMessage.builder()
            .id(UUID.randomUUID().toString())
            .roomId(roomId)
            .senderId(userId)
            .senderName(request.getUsername())
            .type(ChatMessage.MessageType.JOIN)
            .content(request.getUsername() + " joined the chat")
            .timestamp(LocalDateTime.now())
            .build();

        messagingTemplate.convertAndSend("/topic/room." + roomId, joinMessage);
    }

    @MessageMapping("/chat.typing")
    public void typingIndicator(@Payload TypingEvent event, Principal principal) {
        event.setUserId(principal.getName());

        // Broadcast typing indicator to room (except sender)
        messagingTemplate.convertAndSend(
            "/topic/room." + event.getRoomId() + ".typing",
            event
        );
    }

    // Send private message to specific user
    @MessageMapping("/chat.private")
    public void sendPrivateMessage(@Payload ChatMessage message, Principal principal) {
        message.setSenderId(principal.getName());
        message.setTimestamp(LocalDateTime.now());

        chatService.saveMessage(message);

        // Send to specific user
        messagingTemplate.convertAndSendToUser(
            message.getRecipientId(),
            "/queue/private",
            message
        );
    }
}

// --- Service ---
@Service
@RequiredArgsConstructor
@Transactional
public class ChatService {

    private final ChatMessageRepository messageRepository;
    private final ChatRoomRepository roomRepository;

    public void saveMessage(ChatMessage message) {
        ChatMessageEntity entity = ChatMessageEntity.builder()
            .id(message.getId())
            .roomId(message.getRoomId())
            .senderId(message.getSenderId())
            .content(message.getContent())
            .type(message.getType().name())
            .timestamp(message.getTimestamp())
            .build();

        messageRepository.save(entity);
    }

    @Transactional(readOnly = true)
    public List<ChatMessage> getMessageHistory(String roomId, int limit) {
        return messageRepository.findByRoomIdOrderByTimestampDesc(roomId, PageRequest.of(0, limit))
            .stream()
            .map(this::toDto)
            .collect(Collectors.toList());
    }

    public void addUserToRoom(String roomId, String userId) {
        ChatRoomEntity room = roomRepository.findById(roomId)
            .orElseThrow(() -> new ResourceNotFoundException("Room", roomId));
        room.getParticipants().add(userId);
        roomRepository.save(room);
    }
}
```

---

## 2. Server-Sent Events (SSE)

SSE provides a unidirectional channel from server to client, simpler than WebSocket for server-push scenarios.

### 2.1 When to Use SSE vs WebSocket

| Aspect | SSE | WebSocket |
|--------|-----|-----------|
| Direction | Server to client only | Bidirectional |
| Protocol | HTTP | WebSocket (upgraded from HTTP) |
| Reconnection | Built-in automatic | Manual implementation |
| Data format | Text only | Text and binary |
| Browser support | All modern browsers | All modern browsers |
| Firewall/proxy | HTTP-friendly | May have issues |
| Use cases | Notifications, live feeds, dashboards | Chat, gaming, collaborative editing |

**Use SSE when:**
- You only need server-to-client updates
- You want automatic reconnection
- You need HTTP/2 multiplexing benefits
- Simpler infrastructure is preferred

**Use WebSocket when:**
- You need bidirectional communication
- You need binary data transfer
- Low latency is critical
- High-frequency messages in both directions

### 2.2 Spring WebFlux SSE Implementation

```java
@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class SSEController {

    private final NotificationService notificationService;
    private final Sinks.Many<ServerSentEvent<Notification>> sink;

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Notification>> streamNotifications(
            @AuthenticationPrincipal UserDetails user) {

        String userId = user.getUsername();

        return notificationService.getNotificationStream(userId)
            .map(notification -> ServerSentEvent.<Notification>builder()
                .id(notification.getId())
                .event(notification.getType())
                .data(notification)
                .retry(Duration.ofSeconds(5))
                .build())
            .doOnSubscribe(sub -> log.info("SSE connected: user={}", userId))
            .doOnCancel(() -> log.info("SSE disconnected: user={}", userId));
    }

    // Heartbeat to keep connection alive
    @GetMapping(value = "/heartbeat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> heartbeat() {
        return Flux.interval(Duration.ofSeconds(30))
            .map(seq -> ServerSentEvent.<String>builder()
                .event("heartbeat")
                .data("ping")
                .build());
    }
}

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final Map<String, Sinks.Many<Notification>> userSinks = new ConcurrentHashMap<>();

    public Flux<Notification> getNotificationStream(String userId) {
        Sinks.Many<Notification> sink = userSinks.computeIfAbsent(
            userId,
            k -> Sinks.many().multicast().onBackpressureBuffer(256)
        );
        return sink.asFlux();
    }

    public void sendNotification(String userId, Notification notification) {
        Sinks.Many<Notification> sink = userSinks.get(userId);
        if (sink != null) {
            sink.tryEmitNext(notification);
        }
    }

    public void broadcastNotification(Notification notification) {
        userSinks.values().forEach(sink -> sink.tryEmitNext(notification));
    }
}
```

**Client-side SSE handling:**

```javascript
class SSEClient {
    constructor(url) {
        this.url = url;
        this.eventSource = null;
    }

    connect() {
        this.eventSource = new EventSource(this.url, { withCredentials: true });

        this.eventSource.onopen = () => {
            console.log('SSE connection opened');
        };

        this.eventSource.onmessage = (event) => {
            const data = JSON.parse(event.data);
            this.handleNotification(data);
        };

        // Custom event types
        this.eventSource.addEventListener('order_update', (event) => {
            const order = JSON.parse(event.data);
            this.handleOrderUpdate(order);
        });

        this.eventSource.onerror = (error) => {
            console.error('SSE error:', error);
            // Browser handles automatic reconnection
        };
    }

    disconnect() {
        if (this.eventSource) {
            this.eventSource.close();
        }
    }
}
```

---

## 3. Long Polling

Fallback mechanism when WebSocket/SSE are not available.

### 3.1 DeferredResult in Spring

```java
@RestController
@RequestMapping("/api/v1/poll")
@RequiredArgsConstructor
public class LongPollingController {

    private final Map<String, DeferredResult<ResponseEntity<List<Event>>>> waitingRequests
        = new ConcurrentHashMap<>();

    @GetMapping("/events")
    public DeferredResult<ResponseEntity<List<Event>>> pollEvents(
            @RequestParam String clientId,
            @RequestParam(defaultValue = "30000") long timeout) {

        DeferredResult<ResponseEntity<List<Event>>> deferredResult =
            new DeferredResult<>(timeout, ResponseEntity.noContent().build());

        deferredResult.onCompletion(() -> waitingRequests.remove(clientId));
        deferredResult.onTimeout(() -> waitingRequests.remove(clientId));

        waitingRequests.put(clientId, deferredResult);

        return deferredResult;
    }

    // Called when new events are available
    public void pushEvents(String clientId, List<Event> events) {
        DeferredResult<ResponseEntity<List<Event>>> deferredResult =
            waitingRequests.remove(clientId);

        if (deferredResult != null) {
            deferredResult.setResult(ResponseEntity.ok(events));
        }
    }
}
```

---

## 4. Event Streaming with Kafka

### 4.1 Real-Time Event Processing

```java
@Configuration
@EnableKafka
public class KafkaConfig {

    @Bean
    public ConsumerFactory<String, Event> consumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "realtime-processor");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JsonDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(JsonDeserializer.TRUSTED_PACKAGES, "com.example.events");

        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, Event> kafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, Event> factory =
            new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory());
        factory.setConcurrency(3);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
        return factory;
    }
}

@Component
@RequiredArgsConstructor
@Slf4j
public class RealTimeEventProcessor {

    private final SimpMessagingTemplate messagingTemplate;
    private final EventService eventService;

    @KafkaListener(topics = "order-events", groupId = "realtime-processor")
    public void processOrderEvent(
            @Payload OrderEvent event,
            @Header(KafkaHeaders.RECEIVED_KEY) String key,
            Acknowledgment ack) {

        try {
            log.info("Processing order event: orderId={}, type={}",
                     event.getOrderId(), event.getType());

            // Process event
            eventService.process(event);

            // Push to connected clients via WebSocket
            messagingTemplate.convertAndSendToUser(
                event.getUserId(),
                "/queue/orders",
                event
            );

            ack.acknowledge();

        } catch (Exception e) {
            log.error("Failed to process event: {}", event, e);
            // Don't acknowledge - will be redelivered
        }
    }
}
```

### 4.2 Kafka Streams for Transformations

```java
@Configuration
@EnableKafkaStreams
public class KafkaStreamsConfig {

    @Bean(name = KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME)
    public KafkaStreamsConfiguration kStreamsConfig() {
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "realtime-analytics");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.String().getClass());
        props.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, JsonSerde.class);
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);

        return new KafkaStreamsConfiguration(props);
    }

    @Bean
    public KStream<String, OrderEvent> orderAnalyticsStream(StreamsBuilder builder) {
        KStream<String, OrderEvent> orders = builder.stream("order-events");

        // Real-time order count per customer (tumbling window)
        orders
            .groupBy((key, event) -> event.getCustomerId())
            .windowedBy(TimeWindows.ofSizeWithNoGrace(Duration.ofMinutes(5)))
            .count(Materialized.as("order-counts"))
            .toStream()
            .map((windowedKey, count) -> KeyValue.pair(
                windowedKey.key(),
                new CustomerOrderCount(windowedKey.key(), count, windowedKey.window().endTime())
            ))
            .to("customer-order-counts");

        return orders;
    }
}
```

### 4.3 Windowing Operations

```java
@Component
public class WindowedAggregations {

    @Autowired
    private StreamsBuilder builder;

    public void configureStreams() {
        KStream<String, TransactionEvent> transactions =
            builder.stream("transactions");

        // --- Tumbling Window (fixed, non-overlapping) ---
        // Count transactions per account every 1 minute
        transactions
            .groupByKey()
            .windowedBy(TimeWindows.ofSizeWithNoGrace(Duration.ofMinutes(1)))
            .count()
            .toStream()
            .to("transaction-counts-per-minute");

        // --- Hopping Window (overlapping) ---
        // Average transaction amount: 5-minute window, advancing every 1 minute
        transactions
            .groupByKey()
            .windowedBy(TimeWindows.ofSizeAndGrace(Duration.ofMinutes(5), Duration.ofSeconds(30))
                .advanceBy(Duration.ofMinutes(1)))
            .aggregate(
                TransactionAggregate::new,
                (key, txn, agg) -> agg.add(txn.getAmount()),
                Materialized.with(Serdes.String(), new TransactionAggregateSerde())
            )
            .toStream()
            .mapValues(TransactionAggregate::getAverage)
            .to("avg-transaction-amount");

        // --- Sliding Window ---
        // Detect if more than 10 transactions in any 1-minute sliding window
        transactions
            .groupByKey()
            .windowedBy(SlidingWindows.ofTimeDifferenceWithNoGrace(Duration.ofMinutes(1)))
            .count()
            .filter((windowedKey, count) -> count > 10)
            .toStream()
            .to("fraud-alerts");

        // --- Session Window ---
        // Group user activity into sessions (gap of 5 minutes ends session)
        transactions
            .groupBy((key, txn) -> txn.getUserId())
            .windowedBy(SessionWindows.ofInactivityGapWithNoGrace(Duration.ofMinutes(5)))
            .count()
            .toStream()
            .to("user-sessions");
    }
}
```

### 4.4 Exactly-Once Semantics

```java
@Configuration
public class ExactlyOnceKafkaConfig {

    @Bean
    public ProducerFactory<String, Object> producerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.RETRIES_CONFIG, Integer.MAX_VALUE);
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
        props.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, "order-processor-tx");

        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTransactionManager<String, Object> kafkaTransactionManager(
            ProducerFactory<String, Object> producerFactory) {
        return new KafkaTransactionManager<>(producerFactory);
    }
}

@Service
@RequiredArgsConstructor
public class TransactionalEventProcessor {

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final OrderRepository orderRepository;

    @Transactional
    public void processOrderWithExactlyOnce(OrderEvent event) {
        kafkaTemplate.executeInTransaction(operations -> {
            // Process and save to database
            Order order = orderRepository.save(event.toOrder());

            // Produce output event (part of same transaction)
            operations.send("order-processed", order.getId(),
                           new OrderProcessedEvent(order));

            return null;
        });
    }
}
```

---

## 5. Pub/Sub Patterns

### 5.1 Redis Pub/Sub

```java
@Configuration
public class RedisPubSubConfig {

    @Bean
    public RedisMessageListenerContainer redisContainer(
            RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }

    @Bean
    public ChannelTopic orderTopic() {
        return new ChannelTopic("orders");
    }

    @Bean
    public ChannelTopic notificationTopic() {
        return new ChannelTopic("notifications");
    }
}

@Service
@RequiredArgsConstructor
public class RedisPublisher {

    private final RedisTemplate<String, Object> redisTemplate;

    public void publishOrderUpdate(OrderUpdate update) {
        redisTemplate.convertAndSend("orders", update);
    }

    public void publishNotification(Notification notification) {
        redisTemplate.convertAndSend("notifications", notification);
    }

    // Pattern-based publish (e.g., orders.created, orders.shipped)
    public void publishToPattern(String channel, Object message) {
        redisTemplate.convertAndSend(channel, message);
    }
}

@Component
@RequiredArgsConstructor
@Slf4j
public class RedisSubscriber implements MessageListener {

    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String channel = new String(message.getChannel());
            String body = new String(message.getBody());

            log.debug("Received message on channel {}: {}", channel, body);

            if (channel.equals("orders")) {
                OrderUpdate update = objectMapper.readValue(body, OrderUpdate.class);
                messagingTemplate.convertAndSend("/topic/orders", update);
            } else if (channel.equals("notifications")) {
                Notification notification = objectMapper.readValue(body, Notification.class);
                messagingTemplate.convertAndSendToUser(
                    notification.getUserId(),
                    "/queue/notifications",
                    notification
                );
            }
        } catch (Exception e) {
            log.error("Failed to process Redis message", e);
        }
    }
}

// Dynamic subscription management
@Service
@RequiredArgsConstructor
public class DynamicSubscriptionService {

    private final RedisMessageListenerContainer container;
    private final RedisSubscriber subscriber;
    private final Map<String, PatternTopic> activeSubscriptions = new ConcurrentHashMap<>();

    public void subscribeToPattern(String pattern) {
        PatternTopic topic = new PatternTopic(pattern);
        container.addMessageListener(subscriber, topic);
        activeSubscriptions.put(pattern, topic);
    }

    public void unsubscribeFromPattern(String pattern) {
        PatternTopic topic = activeSubscriptions.remove(pattern);
        if (topic != null) {
            container.removeMessageListener(subscriber, topic);
        }
    }
}
```

### 5.2 Topic-based vs Queue-based Messaging

```java
// Topic-based: One-to-many (broadcast)
// All subscribers receive every message
@Component
public class TopicBasedMessaging {

    @JmsListener(destination = "order.events", containerFactory = "topicListenerFactory")
    public void handleOrderEvent(OrderEvent event) {
        // Every instance receives this
    }
}

@Bean
public JmsListenerContainerFactory<?> topicListenerFactory(ConnectionFactory cf) {
    DefaultJmsListenerContainerFactory factory = new DefaultJmsListenerContainerFactory();
    factory.setConnectionFactory(cf);
    factory.setPubSubDomain(true); // Topic mode
    return factory;
}

// Queue-based: Point-to-point (competing consumers)
// Only one consumer receives each message
@Component
public class QueueBasedMessaging {

    @JmsListener(destination = "order.processing", containerFactory = "queueListenerFactory")
    public void processOrder(Order order) {
        // Only one instance processes each order
    }
}

@Bean
public JmsListenerContainerFactory<?> queueListenerFactory(ConnectionFactory cf) {
    DefaultJmsListenerContainerFactory factory = new DefaultJmsListenerContainerFactory();
    factory.setConnectionFactory(cf);
    factory.setPubSubDomain(false); // Queue mode
    factory.setConcurrency("3-10");
    return factory;
}
```

---

## 6. Real-Time Notifications

### 6.1 Push Notification Architecture (FCM/APNs)

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class PushNotificationService {

    private final FirebaseMessaging firebaseMessaging;
    private final DeviceTokenRepository deviceTokenRepository;

    public void sendPushNotification(String userId, PushNotificationRequest request) {
        List<DeviceToken> tokens = deviceTokenRepository.findByUserId(userId);

        if (tokens.isEmpty()) {
            log.warn("No device tokens found for user: {}", userId);
            return;
        }

        List<String> tokenStrings = tokens.stream()
            .map(DeviceToken::getToken)
            .collect(Collectors.toList());

        MulticastMessage message = MulticastMessage.builder()
            .setNotification(Notification.builder()
                .setTitle(request.getTitle())
                .setBody(request.getBody())
                .build())
            .putAllData(request.getData())
            .setAndroidConfig(AndroidConfig.builder()
                .setPriority(AndroidConfig.Priority.HIGH)
                .setNotification(AndroidNotification.builder()
                    .setClickAction("OPEN_ACTIVITY")
                    .build())
                .build())
            .setApnsConfig(ApnsConfig.builder()
                .setAps(Aps.builder()
                    .setSound("default")
                    .setBadge(1)
                    .build())
                .build())
            .addAllTokens(tokenStrings)
            .build();

        try {
            BatchResponse response = firebaseMessaging.sendMulticast(message);
            log.info("Push notification sent: success={}, failure={}",
                     response.getSuccessCount(), response.getFailureCount());

            // Handle failed tokens (remove invalid ones)
            handleFailedTokens(tokens, response.getResponses());

        } catch (FirebaseMessagingException e) {
            log.error("Failed to send push notification", e);
            throw new NotificationException("Push notification failed", e);
        }
    }

    private void handleFailedTokens(List<DeviceToken> tokens,
                                    List<SendResponse> responses) {
        for (int i = 0; i < responses.size(); i++) {
            if (!responses.get(i).isSuccessful()) {
                FirebaseMessagingException ex = responses.get(i).getException();
                if (ex.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                    deviceTokenRepository.delete(tokens.get(i));
                    log.info("Removed invalid device token: {}", tokens.get(i).getToken());
                }
            }
        }
    }
}
```

### 6.2 In-App Notification Service

```java
@Entity
@Table(name = "notifications", indexes = {
    @Index(name = "idx_notifications_user", columnList = "user_id, created_at DESC"),
    @Index(name = "idx_notifications_unread", columnList = "user_id, is_read")
})
@Data
@Builder
public class NotificationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String body;

    @Column(columnDefinition = "JSON")
    private String data;

    @Column(name = "is_read", nullable = false)
    private boolean read = false;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}

@Service
@RequiredArgsConstructor
@Transactional
public class InAppNotificationService {

    private final NotificationRepository notificationRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final PushNotificationService pushService;
    private final NotificationPreferenceService preferenceService;

    public void createNotification(CreateNotificationRequest request) {
        // Check user preferences
        NotificationPreference prefs = preferenceService.getPreferences(request.getUserId());

        if (!prefs.isEnabled(request.getType())) {
            return;
        }

        // Save to database
        NotificationEntity entity = NotificationEntity.builder()
            .userId(request.getUserId())
            .type(request.getType())
            .title(request.getTitle())
            .body(request.getBody())
            .data(objectMapper.writeValueAsString(request.getData()))
            .createdAt(LocalDateTime.now())
            .build();

        notificationRepository.save(entity);

        NotificationResponse response = toResponse(entity);

        // Send real-time via WebSocket
        if (prefs.isInAppEnabled()) {
            messagingTemplate.convertAndSendToUser(
                request.getUserId(),
                "/queue/notifications",
                response
            );
        }

        // Send push notification
        if (prefs.isPushEnabled()) {
            pushService.sendPushNotification(request.getUserId(),
                PushNotificationRequest.builder()
                    .title(request.getTitle())
                    .body(request.getBody())
                    .data(request.getData())
                    .build());
        }
    }

    public void markAsRead(String userId, Long notificationId) {
        notificationRepository.findByIdAndUserId(notificationId, userId)
            .ifPresent(notification -> {
                notification.setRead(true);
                notification.setReadAt(LocalDateTime.now());
                notificationRepository.save(notification);
            });
    }

    public void markAllAsRead(String userId) {
        notificationRepository.markAllAsRead(userId, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(String userId) {
        return notificationRepository.countByUserIdAndReadFalse(userId);
    }
}
```

### 6.3 Notification Preference Management

```java
@Entity
@Table(name = "notification_preferences")
@Data
public class NotificationPreference {

    @Id
    private String userId;

    @Column(name = "in_app_enabled")
    private boolean inAppEnabled = true;

    @Column(name = "push_enabled")
    private boolean pushEnabled = true;

    @Column(name = "email_enabled")
    private boolean emailEnabled = true;

    @ElementCollection
    @CollectionTable(name = "notification_type_settings")
    @MapKeyColumn(name = "notification_type")
    @Column(name = "enabled")
    private Map<String, Boolean> typeSettings = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "quiet_hours")
    private Set<QuietHourRange> quietHours = new HashSet<>();

    public boolean isEnabled(String notificationType) {
        if (isQuietHour()) {
            return false;
        }
        return typeSettings.getOrDefault(notificationType, true);
    }

    private boolean isQuietHour() {
        LocalTime now = LocalTime.now();
        return quietHours.stream()
            .anyMatch(range -> range.contains(now));
    }
}
```

---

## 7. Presence System

### 7.1 Online/Offline Detection

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class PresenceService {

    private final StringRedisTemplate redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;

    private static final String PRESENCE_KEY_PREFIX = "presence:";
    private static final Duration PRESENCE_TTL = Duration.ofSeconds(60);
    private static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(30);

    public void setUserOnline(String userId) {
        String key = PRESENCE_KEY_PREFIX + userId;
        PresenceInfo info = PresenceInfo.builder()
            .userId(userId)
            .status(PresenceStatus.ONLINE)
            .lastSeen(Instant.now())
            .build();

        redisTemplate.opsForValue().set(key, toJson(info), PRESENCE_TTL);

        // Broadcast presence update
        broadcastPresenceChange(userId, PresenceStatus.ONLINE);
    }

    public void setUserOffline(String userId) {
        String key = PRESENCE_KEY_PREFIX + userId;

        // Update last seen before removing
        PresenceInfo info = getPresenceInfo(userId);
        if (info != null) {
            info.setStatus(PresenceStatus.OFFLINE);
            info.setLastSeen(Instant.now());
            redisTemplate.opsForValue().set(key, toJson(info), Duration.ofDays(7));
        }

        broadcastPresenceChange(userId, PresenceStatus.OFFLINE);
    }

    public void heartbeat(String userId) {
        String key = PRESENCE_KEY_PREFIX + userId;

        // Extend TTL on heartbeat
        Boolean exists = redisTemplate.expire(key, PRESENCE_TTL);

        if (Boolean.FALSE.equals(exists)) {
            // Key expired, user was offline - set online again
            setUserOnline(userId);
        }
    }

    public PresenceStatus getUserStatus(String userId) {
        PresenceInfo info = getPresenceInfo(userId);
        return info != null ? info.getStatus() : PresenceStatus.OFFLINE;
    }

    public Map<String, PresenceStatus> getBulkPresence(Set<String> userIds) {
        List<String> keys = userIds.stream()
            .map(id -> PRESENCE_KEY_PREFIX + id)
            .collect(Collectors.toList());

        List<String> values = redisTemplate.opsForValue().multiGet(keys);

        Map<String, PresenceStatus> result = new HashMap<>();
        int i = 0;
        for (String userId : userIds) {
            String value = values.get(i++);
            if (value != null) {
                PresenceInfo info = fromJson(value);
                result.put(userId, info.getStatus());
            } else {
                result.put(userId, PresenceStatus.OFFLINE);
            }
        }
        return result;
    }

    private void broadcastPresenceChange(String userId, PresenceStatus status) {
        PresenceUpdate update = new PresenceUpdate(userId, status, Instant.now());
        messagingTemplate.convertAndSend("/topic/presence", update);
    }
}
```

### 7.2 Heartbeat Mechanism (Server-side)

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class PresenceHeartbeatHandler {

    private final PresenceService presenceService;
    private final Map<String, ScheduledFuture<?>> heartbeatTasks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);

    @EventListener
    public void handleSessionConnected(SessionConnectedEvent event) {
        String userId = getUserId(event);
        if (userId != null) {
            presenceService.setUserOnline(userId);
            startHeartbeat(userId);
        }
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        String userId = getUserId(event);
        if (userId != null) {
            stopHeartbeat(userId);
            presenceService.setUserOffline(userId);
        }
    }

    private void startHeartbeat(String userId) {
        ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(
            () -> presenceService.heartbeat(userId),
            30, 30, TimeUnit.SECONDS
        );
        heartbeatTasks.put(userId, task);
    }

    private void stopHeartbeat(String userId) {
        ScheduledFuture<?> task = heartbeatTasks.remove(userId);
        if (task != null) {
            task.cancel(false);
        }
    }

    private String getUserId(ApplicationEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(
            ((SessionConnectedEvent) event).getMessage());
        return headers.getUser() != null ? headers.getUser().getName() : null;
    }
}
```

---

## 8. Rate Limiting for Real-Time

### 8.1 Throttling WebSocket Messages

```java
@Component
@RequiredArgsConstructor
public class WebSocketRateLimiter implements ChannelInterceptor {

    private final Map<String, RateLimiter> rateLimiters = new ConcurrentHashMap<>();
    private static final int MESSAGES_PER_SECOND = 10;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor =
            MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor != null && StompCommand.SEND.equals(accessor.getCommand())) {
            String sessionId = accessor.getSessionId();

            RateLimiter limiter = rateLimiters.computeIfAbsent(
                sessionId,
                k -> RateLimiter.create(MESSAGES_PER_SECOND)
            );

            if (!limiter.tryAcquire()) {
                throw new RateLimitExceededException(
                    "Message rate limit exceeded. Max " + MESSAGES_PER_SECOND + " messages/second"
                );
            }
        }

        return message;
    }
}
```

### 8.2 Backpressure with Reactor/WebFlux

```java
@Service
public class BackpressureAwareEventProcessor {

    private final Sinks.Many<Event> eventSink = Sinks.many()
        .multicast()
        .onBackpressureBuffer(1000, event -> {
            log.warn("Dropped event due to backpressure: {}", event.getId());
        });

    public Flux<Event> getEventStream() {
        return eventSink.asFlux()
            // Apply backpressure strategies
            .onBackpressureBuffer(500, BufferOverflowStrategy.DROP_OLDEST)
            // Rate limit to prevent overwhelming clients
            .limitRate(100)
            // Batch events for efficiency
            .bufferTimeout(10, Duration.ofMillis(100))
            .flatMap(Flux::fromIterable);
    }

    public void publishEvent(Event event) {
        Sinks.EmitResult result = eventSink.tryEmitNext(event);

        if (result.isFailure()) {
            if (result == Sinks.EmitResult.FAIL_OVERFLOW) {
                log.warn("Event sink overflow, applying backpressure");
            } else {
                log.error("Failed to emit event: {}", result);
            }
        }
    }
}

// WebFlux controller with backpressure
@RestController
@RequestMapping("/api/v1/stream")
public class StreamController {

    @Autowired
    private BackpressureAwareEventProcessor processor;

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Event>> streamEvents() {
        return processor.getEventStream()
            .map(event -> ServerSentEvent.<Event>builder()
                .id(event.getId())
                .data(event)
                .build())
            // Client-side backpressure: prefetch 10, request 10 more when half consumed
            .limitRate(10, 5)
            // Timeout if no events for 60 seconds (send heartbeat instead)
            .timeout(Duration.ofSeconds(60), Flux.just(heartbeatEvent()))
            .repeat();
    }
}
```

---

## Summary

| Pattern | Use Case | Latency | Complexity |
|---------|----------|---------|------------|
| WebSocket | Bidirectional, real-time chat | < 50ms | High |
| SSE | Server push, live feeds | < 100ms | Low |
| Long Polling | Fallback, legacy support | 1-30s | Low |
| Kafka Streams | Event processing, analytics | 100ms-1s | High |
| Redis Pub/Sub | Simple broadcast, caching | < 10ms | Low |
| Push Notifications | Mobile alerts | 1-5s | Medium |

### Decision Matrix

```
Need bidirectional? ──Yes──> WebSocket
        │
        No
        │
Need binary data? ──Yes──> WebSocket
        │
        No
        │
Server-only push? ──Yes──> SSE
        │
        No
        │
Cross-server broadcast? ──Yes──> Redis Pub/Sub or Kafka
        │
        No
        │
Mobile notifications? ──Yes──> FCM/APNs
```

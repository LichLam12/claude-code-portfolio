# E-Commerce Order Management System

Comprehensive guide for implementing order management in e-commerce applications using Spring Boot.

---

## Order Lifecycle State Machine

### State Definitions

| State | Description | Actions Available |
|-------|-------------|-------------------|
| `CART` | Items in shopping cart, not yet placed | Add/Remove items, Apply coupon |
| `PLACED` | Order submitted, awaiting confirmation | Cancel |
| `CONFIRMED` | Payment verified, order accepted | Cancel (with refund) |
| `PROCESSING` | Order being prepared/packed | - |
| `SHIPPED` | Order dispatched to carrier | Track |
| `DELIVERED` | Order received by customer | Return, Review |
| `COMPLETED` | Order finalized (past return window) | Review |
| `CANCELLED` | Order cancelled before shipping | - |
| `RETURN_REQUESTED` | Customer initiated return | - |
| `RETURNED` | Items returned and received | - |
| `REFUNDED` | Refund processed | - |

### State Transition Diagram

```
                                    ┌──────────────┐
                                    │   CANCELLED  │
                                    └──────────────┘
                                          ▲
                                          │ cancel()
                    ┌─────────────────────┼─────────────────────┐
                    │                     │                     │
              ┌─────┴─────┐         ┌─────┴─────┐         ┌─────┴─────┐
              │   CART    │────────▶│  PLACED   │────────▶│ CONFIRMED │
              └───────────┘ place() └───────────┘ confirm()└───────────┘
                                                                │
                                                                │ process()
                                                                ▼
┌───────────┐           ┌───────────┐           ┌───────────┐  ┌───────────┐
│  REFUNDED │◀──────────│ RETURNED  │◀──────────│  RETURN   │◀─│PROCESSING │
└───────────┘  refund() └───────────┘  receive()│ REQUESTED │  └───────────┘
                              ▲                 └───────────┘        │
                              │                       ▲              │ ship()
                              │ return()              │              ▼
                              │                       │        ┌───────────┐
                        ┌─────┴─────┐                 │        │  SHIPPED  │
                        │ COMPLETED │─────────────────┘        └───────────┘
                        └───────────┘                                │
                              ▲                                      │ deliver()
                              │ complete()                           ▼
                              │                                ┌───────────┐
                              └────────────────────────────────│ DELIVERED │
                                                               └───────────┘
```

### Order State Enum

```java
public enum OrderStatus {
    CART("Cart", false),
    PLACED("Order Placed", false),
    CONFIRMED("Order Confirmed", false),
    PROCESSING("Processing", false),
    SHIPPED("Shipped", false),
    DELIVERED("Delivered", false),
    COMPLETED("Completed", true),
    CANCELLED("Cancelled", true),
    RETURN_REQUESTED("Return Requested", false),
    RETURNED("Returned", false),
    REFUNDED("Refunded", true);

    private final String displayName;
    private final boolean terminal;

    OrderStatus(String displayName, boolean terminal) {
        this.displayName = displayName;
        this.terminal = terminal;
    }

    public String getDisplayName() { return displayName; }
    public boolean isTerminal() { return terminal; }
}
```

### State Machine Implementation

```java
@Component
public class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> VALID_TRANSITIONS;

    static {
        Map<OrderStatus, Set<OrderStatus>> transitions = new EnumMap<>(OrderStatus.class);

        transitions.put(OrderStatus.CART, EnumSet.of(
            OrderStatus.PLACED,
            OrderStatus.CANCELLED
        ));

        transitions.put(OrderStatus.PLACED, EnumSet.of(
            OrderStatus.CONFIRMED,
            OrderStatus.CANCELLED
        ));

        transitions.put(OrderStatus.CONFIRMED, EnumSet.of(
            OrderStatus.PROCESSING,
            OrderStatus.CANCELLED
        ));

        transitions.put(OrderStatus.PROCESSING, EnumSet.of(
            OrderStatus.SHIPPED,
            OrderStatus.CANCELLED  // Edge case: inventory issue discovered
        ));

        transitions.put(OrderStatus.SHIPPED, EnumSet.of(
            OrderStatus.DELIVERED
        ));

        transitions.put(OrderStatus.DELIVERED, EnumSet.of(
            OrderStatus.COMPLETED,
            OrderStatus.RETURN_REQUESTED
        ));

        transitions.put(OrderStatus.COMPLETED, EnumSet.of(
            OrderStatus.RETURN_REQUESTED  // Within return window
        ));

        transitions.put(OrderStatus.RETURN_REQUESTED, EnumSet.of(
            OrderStatus.RETURNED,
            OrderStatus.DELIVERED  // Return rejected
        ));

        transitions.put(OrderStatus.RETURNED, EnumSet.of(
            OrderStatus.REFUNDED
        ));

        // Terminal states have no outgoing transitions
        transitions.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
        transitions.put(OrderStatus.REFUNDED, EnumSet.noneOf(OrderStatus.class));

        VALID_TRANSITIONS = Collections.unmodifiableMap(transitions);
    }

    /**
     * Validates if transition from current to target status is allowed.
     */
    public boolean canTransition(OrderStatus current, OrderStatus target) {
        if (current == null || target == null) {
            return false;
        }
        Set<OrderStatus> validTargets = VALID_TRANSITIONS.get(current);
        return validTargets != null && validTargets.contains(target);
    }

    /**
     * Performs state transition with validation.
     *
     * @throws InvalidStateTransitionException if transition is not allowed
     */
    public OrderStatus transition(Order order, OrderStatus targetStatus) {
        OrderStatus currentStatus = order.getStatus();

        if (!canTransition(currentStatus, targetStatus)) {
            throw new InvalidStateTransitionException(
                String.format("Cannot transition order %s from %s to %s",
                    order.getOrderNumber(), currentStatus, targetStatus)
            );
        }

        return targetStatus;
    }

    /**
     * Returns all valid next states for the given order.
     */
    public Set<OrderStatus> getValidNextStates(OrderStatus current) {
        return VALID_TRANSITIONS.getOrDefault(current, EnumSet.noneOf(OrderStatus.class));
    }
}
```

### Order State Transition Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderStateTransitionService {

    private final OrderStateMachine stateMachine;
    private final OrderRepository orderRepository;
    private final OrderEventPublisher eventPublisher;
    private final List<OrderStateHandler> stateHandlers;

    @Transactional
    public Order transitionTo(Long orderId, OrderStatus targetStatus, String reason) {
        Order order = orderRepository.findById(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));

        OrderStatus previousStatus = order.getStatus();

        // Validate transition
        OrderStatus newStatus = stateMachine.transition(order, targetStatus);

        // Execute pre-transition handlers
        stateHandlers.stream()
            .filter(h -> h.supports(previousStatus, newStatus))
            .forEach(h -> h.beforeTransition(order));

        // Update order
        order.setStatus(newStatus);
        order.setStatusChangedAt(LocalDateTime.now());
        order.setStatusChangeReason(reason);

        // Add to status history
        OrderStatusHistory history = OrderStatusHistory.builder()
            .order(order)
            .fromStatus(previousStatus)
            .toStatus(newStatus)
            .reason(reason)
            .changedAt(LocalDateTime.now())
            .build();
        order.getStatusHistory().add(history);

        Order savedOrder = orderRepository.save(order);

        // Execute post-transition handlers
        stateHandlers.stream()
            .filter(h -> h.supports(previousStatus, newStatus))
            .forEach(h -> h.afterTransition(savedOrder));

        // Publish event
        eventPublisher.publish(new OrderStatusChangedEvent(
            savedOrder.getId(),
            savedOrder.getOrderNumber(),
            previousStatus,
            newStatus,
            reason
        ));

        log.info("Order {} transitioned from {} to {}",
            order.getOrderNumber(), previousStatus, newStatus);

        return savedOrder;
    }
}
```

### State Handler Interface

```java
public interface OrderStateHandler {

    /**
     * Returns true if this handler should process the given transition.
     */
    boolean supports(OrderStatus from, OrderStatus to);

    /**
     * Called before the state transition is persisted.
     */
    default void beforeTransition(Order order) {}

    /**
     * Called after the state transition is persisted.
     */
    default void afterTransition(Order order) {}
}
```

### Example State Handlers

```java
@Component
@RequiredArgsConstructor
public class ShipmentStateHandler implements OrderStateHandler {

    private final InventoryService inventoryService;
    private final ShippingService shippingService;

    @Override
    public boolean supports(OrderStatus from, OrderStatus to) {
        return to == OrderStatus.SHIPPED;
    }

    @Override
    public void beforeTransition(Order order) {
        // Validate shipping label exists
        if (order.getTrackingNumber() == null) {
            throw new BusinessException("MISSING_TRACKING",
                "Tracking number required before marking as shipped");
        }
    }

    @Override
    public void afterTransition(Order order) {
        // Finalize inventory deduction
        inventoryService.finalizeDeduction(order.getId());

        // Notify shipping provider
        shippingService.notifyShipment(order);
    }
}

@Component
@RequiredArgsConstructor
public class CancellationStateHandler implements OrderStateHandler {

    private final InventoryService inventoryService;
    private final PaymentService paymentService;

    @Override
    public boolean supports(OrderStatus from, OrderStatus to) {
        return to == OrderStatus.CANCELLED;
    }

    @Override
    public void beforeTransition(Order order) {
        // Release reserved inventory
        inventoryService.releaseReservation(order.getId());
    }

    @Override
    public void afterTransition(Order order) {
        // Initiate refund if payment was made
        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            paymentService.initiateRefund(order.getId(), order.getTotalAmount(),
                "Order cancelled");
        }
    }
}
```

---

## Inventory Management

### Inventory Model

```java
@Entity
@Table(name = "product_inventory")
public class ProductInventory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, unique = true)
    private Long productId;

    @Column(name = "sku", nullable = false, unique = true)
    private String sku;

    @Column(name = "available_quantity", nullable = false)
    private Integer availableQuantity;

    @Column(name = "reserved_quantity", nullable = false)
    private Integer reservedQuantity = 0;

    @Column(name = "warehouse_location")
    private String warehouseLocation;

    @Column(name = "low_stock_threshold")
    private Integer lowStockThreshold = 10;

    @Version
    private Long version;  // Optimistic locking

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * Returns quantity available for purchase (not reserved).
     */
    public Integer getEffectiveAvailable() {
        return Math.max(0, availableQuantity - reservedQuantity);
    }

    /**
     * Checks if requested quantity can be reserved.
     */
    public boolean canReserve(int quantity) {
        return getEffectiveAvailable() >= quantity;
    }
}
```

### Stock Reservation Entity

```java
@Entity
@Table(name = "inventory_reservation")
public class InventoryReservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id")
    private Long orderId;

    @Column(name = "cart_id")
    private String cartId;  // For guest users

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "sku", nullable = false)
    private String sku;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ReservationStatus status = ReservationStatus.ACTIVE;

    @Column(name = "reserved_at", nullable = false)
    private LocalDateTime reservedAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    public boolean isExpired() {
        return LocalDateTime.now().isAfter(expiresAt);
    }
}

public enum ReservationStatus {
    ACTIVE,      // Soft lock in place
    CONFIRMED,   // Payment confirmed, deducted from available
    RELEASED,    // Released back to available
    EXPIRED      // Timed out
}
```

### Inventory Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class InventoryService {

    private static final Duration RESERVATION_TTL = Duration.ofMinutes(15);
    private static final int MAX_RETRY_ATTEMPTS = 3;

    private final ProductInventoryRepository inventoryRepository;
    private final InventoryReservationRepository reservationRepository;
    private final InventoryEventPublisher eventPublisher;

    /**
     * Reserves stock for checkout (soft lock).
     * Uses optimistic locking to handle concurrent purchases.
     */
    @Transactional
    public ReservationResult reserveStock(String cartId, List<OrderItem> items) {
        List<InventoryReservation> reservations = new ArrayList<>();
        List<String> failedSkus = new ArrayList<>();

        for (OrderItem item : items) {
            try {
                InventoryReservation reservation = reserveItem(cartId, item);
                reservations.add(reservation);
            } catch (InsufficientStockException e) {
                failedSkus.add(item.getSku());
            }
        }

        if (!failedSkus.isEmpty()) {
            // Rollback successful reservations
            reservations.forEach(r -> releaseReservation(r.getId()));
            return ReservationResult.failure(failedSkus);
        }

        return ReservationResult.success(reservations);
    }

    @Retryable(
        value = OptimisticLockException.class,
        maxAttempts = MAX_RETRY_ATTEMPTS,
        backoff = @Backoff(delay = 100, multiplier = 2)
    )
    private InventoryReservation reserveItem(String cartId, OrderItem item) {
        ProductInventory inventory = inventoryRepository
            .findBySku(item.getSku())
            .orElseThrow(() -> new ResourceNotFoundException("Inventory", item.getSku()));

        if (!inventory.canReserve(item.getQuantity())) {
            throw new InsufficientStockException(item.getSku(),
                item.getQuantity(), inventory.getEffectiveAvailable());
        }

        // Update reserved quantity (triggers optimistic lock check)
        inventory.setReservedQuantity(
            inventory.getReservedQuantity() + item.getQuantity()
        );
        inventory.setUpdatedAt(LocalDateTime.now());
        inventoryRepository.save(inventory);

        // Create reservation record
        InventoryReservation reservation = InventoryReservation.builder()
            .cartId(cartId)
            .productId(item.getProductId())
            .sku(item.getSku())
            .quantity(item.getQuantity())
            .status(ReservationStatus.ACTIVE)
            .reservedAt(LocalDateTime.now())
            .expiresAt(LocalDateTime.now().plus(RESERVATION_TTL))
            .build();

        return reservationRepository.save(reservation);
    }

    /**
     * Confirms reservation after payment - deducts from available stock.
     */
    @Transactional
    public void confirmReservation(Long orderId) {
        List<InventoryReservation> reservations = reservationRepository
            .findByOrderIdAndStatus(orderId, ReservationStatus.ACTIVE);

        for (InventoryReservation reservation : reservations) {
            if (reservation.isExpired()) {
                throw new ReservationExpiredException(reservation.getSku());
            }

            ProductInventory inventory = inventoryRepository
                .findBySku(reservation.getSku())
                .orElseThrow();

            // Deduct from available, reduce reserved
            inventory.setAvailableQuantity(
                inventory.getAvailableQuantity() - reservation.getQuantity()
            );
            inventory.setReservedQuantity(
                inventory.getReservedQuantity() - reservation.getQuantity()
            );
            inventoryRepository.save(inventory);

            // Update reservation status
            reservation.setStatus(ReservationStatus.CONFIRMED);
            reservation.setConfirmedAt(LocalDateTime.now());
            reservationRepository.save(reservation);

            // Check low stock threshold
            if (inventory.getAvailableQuantity() <= inventory.getLowStockThreshold()) {
                eventPublisher.publish(new LowStockEvent(
                    inventory.getProductId(),
                    inventory.getSku(),
                    inventory.getAvailableQuantity()
                ));
            }
        }

        log.info("Confirmed {} reservations for order {}", reservations.size(), orderId);
    }

    /**
     * Releases reservation - returns stock to available pool.
     */
    @Transactional
    public void releaseReservation(Long reservationId) {
        InventoryReservation reservation = reservationRepository
            .findById(reservationId)
            .orElseThrow();

        if (reservation.getStatus() != ReservationStatus.ACTIVE) {
            log.warn("Attempted to release non-active reservation: {}", reservationId);
            return;
        }

        ProductInventory inventory = inventoryRepository
            .findBySku(reservation.getSku())
            .orElseThrow();

        // Release reserved quantity
        inventory.setReservedQuantity(
            Math.max(0, inventory.getReservedQuantity() - reservation.getQuantity())
        );
        inventoryRepository.save(inventory);

        reservation.setStatus(ReservationStatus.RELEASED);
        reservationRepository.save(reservation);

        log.info("Released reservation {} for SKU {}", reservationId, reservation.getSku());
    }

    /**
     * Restores inventory after return is processed.
     */
    @Transactional
    public void restoreInventory(String sku, int quantity) {
        ProductInventory inventory = inventoryRepository
            .findBySku(sku)
            .orElseThrow(() -> new ResourceNotFoundException("Inventory", sku));

        inventory.setAvailableQuantity(inventory.getAvailableQuantity() + quantity);
        inventory.setUpdatedAt(LocalDateTime.now());
        inventoryRepository.save(inventory);

        log.info("Restored {} units of SKU {}", quantity, sku);
    }
}
```

### Reservation Expiry Scheduler

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class ReservationExpiryScheduler {

    private final InventoryReservationRepository reservationRepository;
    private final InventoryService inventoryService;

    /**
     * Runs every minute to expire stale reservations.
     */
    @Scheduled(fixedDelay = 60000)
    @Transactional
    public void expireStaleReservations() {
        List<InventoryReservation> expiredReservations = reservationRepository
            .findByStatusAndExpiresAtBefore(
                ReservationStatus.ACTIVE,
                LocalDateTime.now()
            );

        for (InventoryReservation reservation : expiredReservations) {
            try {
                inventoryService.releaseReservation(reservation.getId());
                reservation.setStatus(ReservationStatus.EXPIRED);
                reservationRepository.save(reservation);
            } catch (Exception e) {
                log.error("Failed to expire reservation {}: {}",
                    reservation.getId(), e.getMessage());
            }
        }

        if (!expiredReservations.isEmpty()) {
            log.info("Expired {} stale reservations", expiredReservations.size());
        }
    }
}
```

### Overselling Prevention Query

```java
@Repository
public interface ProductInventoryRepository extends JpaRepository<ProductInventory, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM ProductInventory i WHERE i.sku = :sku")
    Optional<ProductInventory> findBySkuForUpdate(@Param("sku") String sku);

    @Query("""
        SELECT i FROM ProductInventory i
        WHERE i.sku IN :skus
        AND (i.availableQuantity - i.reservedQuantity) > 0
        """)
    List<ProductInventory> findAvailableBySkus(@Param("skus") List<String> skus);

    @Modifying
    @Query("""
        UPDATE ProductInventory i
        SET i.reservedQuantity = i.reservedQuantity + :quantity,
            i.updatedAt = CURRENT_TIMESTAMP
        WHERE i.sku = :sku
        AND (i.availableQuantity - i.reservedQuantity) >= :quantity
        """)
    int reserveIfAvailable(@Param("sku") String sku, @Param("quantity") int quantity);
}
```

---

## Shopping Cart

### Cart Model (Hybrid: Redis for Guests, DB for Logged-in)

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShoppingCart {

    private String cartId;
    private Long userId;  // null for guests
    private List<CartItem> items = new ArrayList<>();
    private String couponCode;
    private BigDecimal subtotal;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime expiresAt;

    @Data
    @Builder
    public static class CartItem {
        private Long productId;
        private String sku;
        private String productName;
        private String imageUrl;
        private Integer quantity;
        private BigDecimal unitPrice;
        private BigDecimal lineTotal;
        private Map<String, String> attributes;  // size, color, etc.
    }

    public void recalculateSubtotal() {
        this.subtotal = items.stream()
            .map(CartItem::getLineTotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
```

### Cart Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class CartService {

    private static final Duration GUEST_CART_TTL = Duration.ofDays(7);
    private static final String CART_KEY_PREFIX = "cart:";

    private final RedisTemplate<String, ShoppingCart> redisTemplate;
    private final CartRepository cartRepository;  // For persistent carts
    private final ProductService productService;
    private final PricingService pricingService;

    /**
     * Gets or creates cart for user/guest.
     */
    public ShoppingCart getOrCreateCart(String cartId, Long userId) {
        if (userId != null) {
            // Logged-in user: check DB first
            return cartRepository.findByUserId(userId)
                .map(this::entityToCart)
                .orElseGet(() -> createNewCart(cartId, userId));
        } else {
            // Guest: check Redis
            ShoppingCart cart = redisTemplate.opsForValue()
                .get(CART_KEY_PREFIX + cartId);
            return cart != null ? cart : createNewCart(cartId, null);
        }
    }

    private ShoppingCart createNewCart(String cartId, Long userId) {
        return ShoppingCart.builder()
            .cartId(cartId)
            .userId(userId)
            .items(new ArrayList<>())
            .subtotal(BigDecimal.ZERO)
            .createdAt(LocalDateTime.now())
            .updatedAt(LocalDateTime.now())
            .expiresAt(LocalDateTime.now().plus(GUEST_CART_TTL))
            .build();
    }

    /**
     * Adds item to cart with current pricing.
     */
    @Transactional
    public ShoppingCart addItem(String cartId, Long userId, AddToCartRequest request) {
        ShoppingCart cart = getOrCreateCart(cartId, userId);

        // Fetch current product info and price
        Product product = productService.getProduct(request.getProductId());
        BigDecimal currentPrice = pricingService.getCurrentPrice(
            request.getProductId(), request.getSku()
        );

        // Check if item already exists
        Optional<ShoppingCart.CartItem> existingItem = cart.getItems().stream()
            .filter(i -> i.getSku().equals(request.getSku()))
            .findFirst();

        if (existingItem.isPresent()) {
            // Update quantity
            ShoppingCart.CartItem item = existingItem.get();
            int newQuantity = item.getQuantity() + request.getQuantity();
            item.setQuantity(newQuantity);
            item.setLineTotal(currentPrice.multiply(BigDecimal.valueOf(newQuantity)));
        } else {
            // Add new item
            ShoppingCart.CartItem newItem = ShoppingCart.CartItem.builder()
                .productId(product.getId())
                .sku(request.getSku())
                .productName(product.getName())
                .imageUrl(product.getThumbnailUrl())
                .quantity(request.getQuantity())
                .unitPrice(currentPrice)
                .lineTotal(currentPrice.multiply(BigDecimal.valueOf(request.getQuantity())))
                .attributes(request.getAttributes())
                .build();
            cart.getItems().add(newItem);
        }

        cart.recalculateSubtotal();
        cart.setUpdatedAt(LocalDateTime.now());

        return saveCart(cart);
    }

    /**
     * Updates item quantity in cart.
     */
    @Transactional
    public ShoppingCart updateItemQuantity(String cartId, Long userId,
                                           String sku, int newQuantity) {
        ShoppingCart cart = getOrCreateCart(cartId, userId);

        if (newQuantity <= 0) {
            return removeItem(cartId, userId, sku);
        }

        cart.getItems().stream()
            .filter(i -> i.getSku().equals(sku))
            .findFirst()
            .ifPresent(item -> {
                item.setQuantity(newQuantity);
                item.setLineTotal(item.getUnitPrice()
                    .multiply(BigDecimal.valueOf(newQuantity)));
            });

        cart.recalculateSubtotal();
        cart.setUpdatedAt(LocalDateTime.now());

        return saveCart(cart);
    }

    /**
     * Removes item from cart.
     */
    @Transactional
    public ShoppingCart removeItem(String cartId, Long userId, String sku) {
        ShoppingCart cart = getOrCreateCart(cartId, userId);

        cart.getItems().removeIf(i -> i.getSku().equals(sku));
        cart.recalculateSubtotal();
        cart.setUpdatedAt(LocalDateTime.now());

        return saveCart(cart);
    }

    /**
     * Merges guest cart into user cart on login.
     */
    @Transactional
    public ShoppingCart mergeCarts(String guestCartId, Long userId) {
        ShoppingCart guestCart = redisTemplate.opsForValue()
            .get(CART_KEY_PREFIX + guestCartId);

        if (guestCart == null || guestCart.getItems().isEmpty()) {
            return getOrCreateCart(null, userId);
        }

        ShoppingCart userCart = getOrCreateCart(null, userId);

        // Merge items (user cart takes precedence for duplicates)
        Set<String> existingSkus = userCart.getItems().stream()
            .map(ShoppingCart.CartItem::getSku)
            .collect(Collectors.toSet());

        guestCart.getItems().stream()
            .filter(item -> !existingSkus.contains(item.getSku()))
            .forEach(item -> userCart.getItems().add(item));

        userCart.recalculateSubtotal();
        userCart.setUpdatedAt(LocalDateTime.now());

        // Delete guest cart
        redisTemplate.delete(CART_KEY_PREFIX + guestCartId);

        return saveCart(userCart);
    }

    private ShoppingCart saveCart(ShoppingCart cart) {
        if (cart.getUserId() != null) {
            // Persist to database
            CartEntity entity = cartToEntity(cart);
            cartRepository.save(entity);
        } else {
            // Store in Redis with TTL
            redisTemplate.opsForValue().set(
                CART_KEY_PREFIX + cart.getCartId(),
                cart,
                GUEST_CART_TTL
            );
        }
        return cart;
    }
}
```

### Cart to Order Conversion

```java
@Service
@RequiredArgsConstructor
public class CartToOrderConverter {

    private final PricingService pricingService;
    private final InventoryService inventoryService;

    /**
     * Converts cart to order with price lock.
     * Validates inventory and locks prices at checkout time.
     */
    public Order convertToOrder(ShoppingCart cart, CheckoutRequest checkoutRequest) {
        // Validate all items are still available
        validateInventory(cart);

        // Lock current prices
        List<OrderItem> orderItems = cart.getItems().stream()
            .map(this::convertToOrderItem)
            .collect(Collectors.toList());

        Order order = Order.builder()
            .orderNumber(generateOrderNumber())
            .userId(cart.getUserId())
            .status(OrderStatus.PLACED)
            .items(orderItems)
            .shippingAddress(checkoutRequest.getShippingAddress())
            .billingAddress(checkoutRequest.getBillingAddress())
            .subtotal(calculateSubtotal(orderItems))
            .createdAt(LocalDateTime.now())
            .build();

        // Set bidirectional relationship
        orderItems.forEach(item -> item.setOrder(order));

        return order;
    }

    private OrderItem convertToOrderItem(ShoppingCart.CartItem cartItem) {
        // Get CURRENT price (price lock at checkout)
        BigDecimal lockedPrice = pricingService.getCurrentPrice(
            cartItem.getProductId(), cartItem.getSku()
        );

        return OrderItem.builder()
            .productId(cartItem.getProductId())
            .sku(cartItem.getSku())
            .productName(cartItem.getProductName())
            .quantity(cartItem.getQuantity())
            .unitPrice(lockedPrice)  // Price locked at checkout time
            .lineTotal(lockedPrice.multiply(BigDecimal.valueOf(cartItem.getQuantity())))
            .attributes(cartItem.getAttributes())
            .build();
    }

    private void validateInventory(ShoppingCart cart) {
        List<String> unavailableSkus = new ArrayList<>();

        for (ShoppingCart.CartItem item : cart.getItems()) {
            if (!inventoryService.isAvailable(item.getSku(), item.getQuantity())) {
                unavailableSkus.add(item.getSku());
            }
        }

        if (!unavailableSkus.isEmpty()) {
            throw new InsufficientStockException(unavailableSkus);
        }
    }

    private String generateOrderNumber() {
        return "ORD-" + System.currentTimeMillis() + "-" +
            ThreadLocalRandom.current().nextInt(1000, 9999);
    }
}
```

---

## Checkout Flow

### Checkout Orchestrator

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class CheckoutOrchestrator {

    private final CartService cartService;
    private final InventoryService inventoryService;
    private final PricingService pricingService;
    private final DiscountService discountService;
    private final TaxService taxService;
    private final PaymentService paymentService;
    private final OrderService orderService;
    private final CartToOrderConverter cartToOrderConverter;

    /**
     * Orchestrates the complete checkout flow.
     *
     * Flow: Validate → Reserve → Calculate → Payment → Confirm
     */
    @Transactional
    public CheckoutResult checkout(String cartId, Long userId, CheckoutRequest request) {
        log.info("Starting checkout for cart: {}, user: {}", cartId, userId);

        try {
            // Step 1: Get and validate cart
            ShoppingCart cart = cartService.getOrCreateCart(cartId, userId);
            validateCart(cart);

            // Step 2: Reserve inventory (soft lock)
            ReservationResult reservation = inventoryService.reserveStock(
                cartId, toOrderItems(cart)
            );
            if (!reservation.isSuccess()) {
                return CheckoutResult.inventoryFailure(reservation.getFailedSkus());
            }

            try {
                // Step 3: Calculate totals
                OrderTotals totals = calculateTotals(cart, request);

                // Step 4: Process payment
                PaymentResult paymentResult = paymentService.processPayment(
                    PaymentRequest.builder()
                        .amount(totals.getGrandTotal())
                        .currency(request.getCurrency())
                        .paymentMethod(request.getPaymentMethod())
                        .customerId(userId)
                        .build()
                );

                if (!paymentResult.isSuccess()) {
                    // Release inventory on payment failure
                    inventoryService.releaseReservations(reservation.getReservationIds());
                    return CheckoutResult.paymentFailure(paymentResult.getErrorMessage());
                }

                // Step 5: Create and confirm order
                Order order = createOrder(cart, request, totals, paymentResult);

                // Step 6: Confirm inventory reservation
                inventoryService.confirmReservation(order.getId());

                // Step 7: Clear cart
                cartService.clearCart(cartId, userId);

                log.info("Checkout completed successfully. Order: {}", order.getOrderNumber());

                return CheckoutResult.success(order);

            } catch (Exception e) {
                // Rollback: release inventory
                inventoryService.releaseReservations(reservation.getReservationIds());
                throw e;
            }

        } catch (Exception e) {
            log.error("Checkout failed for cart {}: {}", cartId, e.getMessage(), e);
            throw new CheckoutException("Checkout failed", e);
        }
    }

    private OrderTotals calculateTotals(ShoppingCart cart, CheckoutRequest request) {
        BigDecimal subtotal = cart.getSubtotal();

        // Apply discounts
        DiscountResult discountResult = discountService.calculateDiscount(
            cart, request.getCouponCode()
        );

        BigDecimal afterDiscount = subtotal.subtract(discountResult.getDiscountAmount());

        // Calculate shipping
        BigDecimal shipping = calculateShipping(cart, request.getShippingAddress());

        // Apply free shipping if applicable
        if (discountResult.isFreeShipping()) {
            shipping = BigDecimal.ZERO;
        }

        // Calculate tax
        TaxResult taxResult = taxService.calculateTax(
            afterDiscount.add(shipping),
            request.getShippingAddress()
        );

        // Grand total
        BigDecimal grandTotal = afterDiscount
            .add(shipping)
            .add(taxResult.getTaxAmount());

        return OrderTotals.builder()
            .subtotal(subtotal)
            .discountAmount(discountResult.getDiscountAmount())
            .discountCode(request.getCouponCode())
            .shipping(shipping)
            .taxAmount(taxResult.getTaxAmount())
            .taxRate(taxResult.getTaxRate())
            .grandTotal(grandTotal)
            .build();
    }
}
```

### Checkout Result

```java
@Data
@Builder
public class CheckoutResult {

    private boolean success;
    private FailureReason failureReason;
    private String errorMessage;
    private Order order;
    private List<String> failedSkus;

    public enum FailureReason {
        INVENTORY_UNAVAILABLE,
        PAYMENT_FAILED,
        VALIDATION_ERROR,
        SYSTEM_ERROR
    }

    public static CheckoutResult success(Order order) {
        return CheckoutResult.builder()
            .success(true)
            .order(order)
            .build();
    }

    public static CheckoutResult inventoryFailure(List<String> failedSkus) {
        return CheckoutResult.builder()
            .success(false)
            .failureReason(FailureReason.INVENTORY_UNAVAILABLE)
            .errorMessage("Some items are no longer available")
            .failedSkus(failedSkus)
            .build();
    }

    public static CheckoutResult paymentFailure(String errorMessage) {
        return CheckoutResult.builder()
            .success(false)
            .failureReason(FailureReason.PAYMENT_FAILED)
            .errorMessage(errorMessage)
            .build();
    }
}
```

---

## Pricing and Discounts

### Discount Types

```java
public enum DiscountType {
    PERCENTAGE,      // 20% off
    FIXED_AMOUNT,    // $10 off
    BUY_X_GET_Y,     // Buy 2 get 1 free
    FREE_SHIPPING,   // Free shipping
    BUNDLE           // Bundle discount
}

@Entity
@Table(name = "coupons")
public class Coupon {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", unique = true, nullable = false)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "discount_type", nullable = false)
    private DiscountType discountType;

    @Column(name = "discount_value", precision = 10, scale = 2)
    private BigDecimal discountValue;

    @Column(name = "minimum_order_amount", precision = 10, scale = 2)
    private BigDecimal minimumOrderAmount;

    @Column(name = "maximum_discount", precision = 10, scale = 2)
    private BigDecimal maximumDiscount;

    @Column(name = "usage_limit")
    private Integer usageLimit;

    @Column(name = "usage_count")
    private Integer usageCount = 0;

    @Column(name = "per_user_limit")
    private Integer perUserLimit = 1;

    @Column(name = "valid_from")
    private LocalDateTime validFrom;

    @Column(name = "valid_until")
    private LocalDateTime validUntil;

    @Column(name = "stackable")
    private Boolean stackable = false;

    @ElementCollection
    @CollectionTable(name = "coupon_product_restrictions")
    private Set<Long> applicableProductIds;

    @ElementCollection
    @CollectionTable(name = "coupon_category_restrictions")
    private Set<Long> applicableCategoryIds;

    public boolean isValid() {
        LocalDateTime now = LocalDateTime.now();
        return (validFrom == null || now.isAfter(validFrom)) &&
               (validUntil == null || now.isBefore(validUntil)) &&
               (usageLimit == null || usageCount < usageLimit);
    }
}
```

### Discount Calculation Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class DiscountService {

    private final CouponRepository couponRepository;
    private final CouponUsageRepository usageRepository;
    private final List<DiscountCalculator> calculators;

    /**
     * Calculates discount for cart.
     * Important: Order of discount application matters!
     *
     * Order: Item-level → Order-level → Shipping
     */
    public DiscountResult calculateDiscount(ShoppingCart cart, String couponCode) {
        if (couponCode == null || couponCode.isBlank()) {
            return DiscountResult.noDiscount();
        }

        Coupon coupon = couponRepository.findByCode(couponCode.toUpperCase())
            .orElseThrow(() -> new InvalidCouponException("Invalid coupon code"));

        // Validate coupon
        validateCoupon(coupon, cart);

        // Find appropriate calculator
        DiscountCalculator calculator = calculators.stream()
            .filter(c -> c.supports(coupon.getDiscountType()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                "No calculator for discount type: " + coupon.getDiscountType()));

        return calculator.calculate(cart, coupon);
    }

    private void validateCoupon(Coupon coupon, ShoppingCart cart) {
        if (!coupon.isValid()) {
            throw new InvalidCouponException("Coupon has expired or reached usage limit");
        }

        if (coupon.getMinimumOrderAmount() != null &&
            cart.getSubtotal().compareTo(coupon.getMinimumOrderAmount()) < 0) {
            throw new InvalidCouponException(String.format(
                "Minimum order amount of %s required", coupon.getMinimumOrderAmount()));
        }

        // Check per-user limit
        if (cart.getUserId() != null && coupon.getPerUserLimit() != null) {
            int userUsageCount = usageRepository.countByUserIdAndCouponId(
                cart.getUserId(), coupon.getId());
            if (userUsageCount >= coupon.getPerUserLimit()) {
                throw new InvalidCouponException("Coupon usage limit reached for this account");
            }
        }
    }
}
```

### Discount Calculators

```java
public interface DiscountCalculator {
    boolean supports(DiscountType type);
    DiscountResult calculate(ShoppingCart cart, Coupon coupon);
}

@Component
public class PercentageDiscountCalculator implements DiscountCalculator {

    @Override
    public boolean supports(DiscountType type) {
        return type == DiscountType.PERCENTAGE;
    }

    @Override
    public DiscountResult calculate(ShoppingCart cart, Coupon coupon) {
        BigDecimal applicableAmount = getApplicableAmount(cart, coupon);
        BigDecimal discountAmount = applicableAmount
            .multiply(coupon.getDiscountValue())
            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        // Apply maximum discount cap
        if (coupon.getMaximumDiscount() != null &&
            discountAmount.compareTo(coupon.getMaximumDiscount()) > 0) {
            discountAmount = coupon.getMaximumDiscount();
        }

        return DiscountResult.builder()
            .discountAmount(discountAmount)
            .discountType(DiscountType.PERCENTAGE)
            .couponCode(coupon.getCode())
            .description(String.format("%s%% off", coupon.getDiscountValue()))
            .build();
    }

    private BigDecimal getApplicableAmount(ShoppingCart cart, Coupon coupon) {
        if (coupon.getApplicableProductIds() == null ||
            coupon.getApplicableProductIds().isEmpty()) {
            return cart.getSubtotal();
        }

        // Only apply to specific products
        return cart.getItems().stream()
            .filter(item -> coupon.getApplicableProductIds().contains(item.getProductId()))
            .map(ShoppingCart.CartItem::getLineTotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}

@Component
public class BuyXGetYCalculator implements DiscountCalculator {

    @Override
    public boolean supports(DiscountType type) {
        return type == DiscountType.BUY_X_GET_Y;
    }

    @Override
    public DiscountResult calculate(ShoppingCart cart, Coupon coupon) {
        // Example: Buy 2 Get 1 Free (value stored as "2,1" in discount_value as string)
        // For simplicity, assuming buy 2 get 1 free
        int buyQuantity = 2;
        int freeQuantity = 1;

        BigDecimal totalDiscount = BigDecimal.ZERO;

        for (ShoppingCart.CartItem item : cart.getItems()) {
            if (coupon.getApplicableProductIds() != null &&
                !coupon.getApplicableProductIds().contains(item.getProductId())) {
                continue;
            }

            int eligibleFreeItems = item.getQuantity() / (buyQuantity + freeQuantity);
            BigDecimal itemDiscount = item.getUnitPrice()
                .multiply(BigDecimal.valueOf(eligibleFreeItems));
            totalDiscount = totalDiscount.add(itemDiscount);
        }

        return DiscountResult.builder()
            .discountAmount(totalDiscount)
            .discountType(DiscountType.BUY_X_GET_Y)
            .couponCode(coupon.getCode())
            .description("Buy 2 Get 1 Free")
            .build();
    }
}
```

---

## Return and Refund

### Return Request Model

```java
@Entity
@Table(name = "return_requests")
public class ReturnRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "return_number", unique = true, nullable = false)
    private String returnNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ReturnStatus status = ReturnStatus.REQUESTED;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false)
    private ReturnReason reason;

    @Column(name = "reason_details", length = 1000)
    private String reasonDetails;

    @OneToMany(mappedBy = "returnRequest", cascade = CascadeType.ALL)
    private List<ReturnItem> items = new ArrayList<>();

    @Column(name = "refund_amount", precision = 10, scale = 2)
    private BigDecimal refundAmount;

    @Column(name = "restocking_fee", precision = 10, scale = 2)
    private BigDecimal restockingFee;

    @Column(name = "requested_at")
    private LocalDateTime requestedAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "received_at")
    private LocalDateTime receivedAt;

    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    @Column(name = "tracking_number")
    private String trackingNumber;

    @Column(name = "inspection_notes", length = 2000)
    private String inspectionNotes;
}

public enum ReturnStatus {
    REQUESTED,
    APPROVED,
    REJECTED,
    SHIPPED_BY_CUSTOMER,
    RECEIVED,
    INSPECTING,
    REFUND_PENDING,
    REFUNDED,
    CLOSED
}

public enum ReturnReason {
    DEFECTIVE,
    WRONG_ITEM,
    NOT_AS_DESCRIBED,
    CHANGED_MIND,
    SIZE_FIT_ISSUE,
    ARRIVED_LATE,
    OTHER
}
```

### Return Service

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ReturnService {

    private static final int RETURN_WINDOW_DAYS = 30;
    private static final BigDecimal RESTOCKING_FEE_PERCENT = new BigDecimal("0.15");

    private final ReturnRequestRepository returnRepository;
    private final OrderRepository orderRepository;
    private final InventoryService inventoryService;
    private final RefundService refundService;
    private final ReturnEventPublisher eventPublisher;

    /**
     * Creates a return request.
     */
    @Transactional
    public ReturnRequest createReturnRequest(Long orderId, CreateReturnRequest request) {
        Order order = orderRepository.findById(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));

        // Validate return eligibility
        validateReturnEligibility(order);

        // Calculate refund amount
        BigDecimal refundAmount = calculateRefundAmount(order, request.getItems());
        BigDecimal restockingFee = calculateRestockingFee(request.getReason(), refundAmount);

        ReturnRequest returnRequest = ReturnRequest.builder()
            .returnNumber(generateReturnNumber())
            .order(order)
            .status(ReturnStatus.REQUESTED)
            .reason(request.getReason())
            .reasonDetails(request.getReasonDetails())
            .refundAmount(refundAmount.subtract(restockingFee))
            .restockingFee(restockingFee)
            .requestedAt(LocalDateTime.now())
            .build();

        // Add return items
        List<ReturnItem> returnItems = request.getItems().stream()
            .map(item -> ReturnItem.builder()
                .returnRequest(returnRequest)
                .orderItem(findOrderItem(order, item.getOrderItemId()))
                .quantity(item.getQuantity())
                .build())
            .collect(Collectors.toList());
        returnRequest.setItems(returnItems);

        ReturnRequest saved = returnRepository.save(returnRequest);

        eventPublisher.publish(new ReturnRequestedEvent(saved));

        log.info("Return request created: {} for order {}",
            saved.getReturnNumber(), order.getOrderNumber());

        return saved;
    }

    /**
     * Approves a return request.
     */
    @Transactional
    public ReturnRequest approveReturn(Long returnId, ApproveReturnRequest request) {
        ReturnRequest returnRequest = returnRepository.findById(returnId)
            .orElseThrow(() -> new ResourceNotFoundException("Return", returnId));

        if (returnRequest.getStatus() != ReturnStatus.REQUESTED) {
            throw new BusinessException("INVALID_STATUS",
                "Return can only be approved from REQUESTED status");
        }

        returnRequest.setStatus(ReturnStatus.APPROVED);
        returnRequest.setApprovedAt(LocalDateTime.now());

        // Generate return shipping label if applicable
        if (request.isProvideShippingLabel()) {
            // Integration with shipping provider
        }

        eventPublisher.publish(new ReturnApprovedEvent(returnRequest));

        return returnRepository.save(returnRequest);
    }

    /**
     * Marks return as received and initiates inspection.
     */
    @Transactional
    public ReturnRequest markReceived(Long returnId, String trackingNumber) {
        ReturnRequest returnRequest = returnRepository.findById(returnId)
            .orElseThrow(() -> new ResourceNotFoundException("Return", returnId));

        returnRequest.setStatus(ReturnStatus.INSPECTING);
        returnRequest.setReceivedAt(LocalDateTime.now());
        returnRequest.setTrackingNumber(trackingNumber);

        return returnRepository.save(returnRequest);
    }

    /**
     * Completes inspection and processes refund.
     */
    @Transactional
    public ReturnRequest completeInspection(Long returnId, InspectionResult result) {
        ReturnRequest returnRequest = returnRepository.findById(returnId)
            .orElseThrow(() -> new ResourceNotFoundException("Return", returnId));

        returnRequest.setInspectionNotes(result.getNotes());

        if (result.isApproved()) {
            // Adjust refund amount based on inspection
            if (result.getAdjustedRefundAmount() != null) {
                returnRequest.setRefundAmount(result.getAdjustedRefundAmount());
            }

            returnRequest.setStatus(ReturnStatus.REFUND_PENDING);

            // Process refund
            refundService.processRefund(
                returnRequest.getOrder().getId(),
                returnRequest.getRefundAmount(),
                "Return: " + returnRequest.getReturnNumber()
            );

            // Restore inventory for items in good condition
            if (result.isRestockable()) {
                restoreInventory(returnRequest);
            }

            returnRequest.setStatus(ReturnStatus.REFUNDED);
            returnRequest.setRefundedAt(LocalDateTime.now());
        } else {
            returnRequest.setStatus(ReturnStatus.REJECTED);
        }

        return returnRepository.save(returnRequest);
    }

    private void validateReturnEligibility(Order order) {
        // Check order status
        if (order.getStatus() != OrderStatus.DELIVERED &&
            order.getStatus() != OrderStatus.COMPLETED) {
            throw new BusinessException("RETURN_NOT_ELIGIBLE",
                "Order must be delivered before return can be requested");
        }

        // Check return window
        LocalDateTime deliveryDate = order.getDeliveredAt();
        if (deliveryDate != null &&
            deliveryDate.plusDays(RETURN_WINDOW_DAYS).isBefore(LocalDateTime.now())) {
            throw new BusinessException("RETURN_WINDOW_EXPIRED",
                "Return window of " + RETURN_WINDOW_DAYS + " days has expired");
        }
    }

    private BigDecimal calculateRefundAmount(Order order, List<ReturnItemRequest> items) {
        BigDecimal total = BigDecimal.ZERO;

        for (ReturnItemRequest item : items) {
            OrderItem orderItem = findOrderItem(order, item.getOrderItemId());
            BigDecimal itemRefund = orderItem.getUnitPrice()
                .multiply(BigDecimal.valueOf(item.getQuantity()));
            total = total.add(itemRefund);
        }

        return total;
    }

    private BigDecimal calculateRestockingFee(ReturnReason reason, BigDecimal refundAmount) {
        // No restocking fee for defective items or wrong items shipped
        if (reason == ReturnReason.DEFECTIVE ||
            reason == ReturnReason.WRONG_ITEM ||
            reason == ReturnReason.NOT_AS_DESCRIBED) {
            return BigDecimal.ZERO;
        }

        // Apply restocking fee for buyer's remorse
        return refundAmount.multiply(RESTOCKING_FEE_PERCENT)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private void restoreInventory(ReturnRequest returnRequest) {
        for (ReturnItem item : returnRequest.getItems()) {
            inventoryService.restoreInventory(
                item.getOrderItem().getSku(),
                item.getQuantity()
            );
        }
    }
}
```

### Partial Refund Calculation

```java
@Service
@RequiredArgsConstructor
public class RefundCalculationService {

    /**
     * Calculates partial refund considering proportional discount distribution.
     */
    public PartialRefundResult calculatePartialRefund(Order order, List<RefundItem> items) {
        BigDecimal totalOrderValue = order.getSubtotal();
        BigDecimal totalDiscount = order.getDiscountAmount();

        BigDecimal refundSubtotal = BigDecimal.ZERO;
        BigDecimal proportionalDiscount = BigDecimal.ZERO;

        for (RefundItem item : items) {
            OrderItem orderItem = findOrderItem(order, item.getOrderItemId());
            BigDecimal itemValue = orderItem.getUnitPrice()
                .multiply(BigDecimal.valueOf(item.getQuantity()));

            refundSubtotal = refundSubtotal.add(itemValue);

            // Calculate proportional discount for this item
            if (totalDiscount.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal itemDiscountRatio = itemValue.divide(
                    totalOrderValue, 4, RoundingMode.HALF_UP);
                proportionalDiscount = proportionalDiscount.add(
                    totalDiscount.multiply(itemDiscountRatio));
            }
        }

        // Calculate proportional tax
        BigDecimal taxRate = order.getTaxAmount().divide(
            order.getSubtotal().subtract(order.getDiscountAmount()),
            4, RoundingMode.HALF_UP);
        BigDecimal taxableAmount = refundSubtotal.subtract(proportionalDiscount);
        BigDecimal proportionalTax = taxableAmount.multiply(taxRate)
            .setScale(2, RoundingMode.HALF_UP);

        // Final refund amount
        BigDecimal refundAmount = refundSubtotal
            .subtract(proportionalDiscount)
            .add(proportionalTax);

        return PartialRefundResult.builder()
            .itemsSubtotal(refundSubtotal)
            .discountApplied(proportionalDiscount)
            .taxRefunded(proportionalTax)
            .totalRefund(refundAmount)
            .build();
    }
}
```

---

## Best Practices Summary

### State Management
- Always use state machine for order transitions
- Log all state changes with reasons
- Implement state handlers for side effects
- Publish events on state changes

### Inventory
- Use optimistic locking for concurrent access
- Implement reservation with TTL
- Always release reservations on failure
- Monitor for low stock alerts

### Checkout
- Validate everything before charging
- Use distributed transactions carefully
- Implement idempotency for payment calls
- Always have rollback mechanisms

### Discounts
- Apply discounts in consistent order
- Cap maximum discounts
- Track coupon usage per user
- Handle edge cases (empty cart, excluded items)

### Returns
- Validate return window
- Calculate proportional refunds correctly
- Consider restocking fees by reason
- Restore inventory only after inspection

---

## Checklist

- [ ] Order state machine covers all transitions
- [ ] Inventory reservation has expiry mechanism
- [ ] Optimistic locking prevents overselling
- [ ] Cart supports both guest and logged-in users
- [ ] Checkout flow is transactional with rollback
- [ ] Discount calculation order is documented
- [ ] Return eligibility is validated
- [ ] Partial refund calculation is proportional
- [ ] Events published for async processing
- [ ] All exceptions have proper error codes

# Trading System Patterns - Stock Market

> Trading systems: correctness + latency + ordering = everything.
> Sai price 1 cent trên 1M shares = loss $10,000.

---

## 1. Core Concepts

### Order Types

```java
public enum OrderType {
    MARKET,          // Execute immediately at current price
    LIMIT,           // Execute only at specified price or better
    STOP,            // Trigger market order when price hits stop price
    STOP_LIMIT,      // Trigger limit order when price hits stop price
    TRAILING_STOP    // Stop price trails market by fixed amount/percentage
}

public enum OrderSide {
    BUY, SELL
}

public enum TimeInForce {
    DAY,             // Cancel at end of trading day
    GTC,             // Good Till Cancelled
    IOC,             // Immediate Or Cancel (partial fill OK)
    FOK,             // Fill Or Kill (all or nothing)
    GTD              // Good Till Date
}
```

### Order Entity

```java
@Entity
@Table(name = "orders", indexes = {
    @Index(name = "idx_orders_symbol_status", columnList = "symbol, status"),
    @Index(name = "idx_orders_account_created", columnList = "account_id, created_at")
})
public class TradeOrder {
    @Id
    private Long id;

    @Column(name = "client_order_id", unique = true)
    private String clientOrderId;          // Idempotency key from client

    @Column(nullable = false)
    private String symbol;                 // AAPL, GOOGL, BTC-USD

    @Enumerated(EnumType.STRING)
    private OrderSide side;                // BUY or SELL

    @Enumerated(EnumType.STRING)
    private OrderType type;

    @Enumerated(EnumType.STRING)
    private TimeInForce timeInForce;

    @Column(precision = 19, scale = 8)
    private BigDecimal quantity;           // Number of shares/units

    @Column(name = "limit_price", precision = 19, scale = 8)
    private BigDecimal limitPrice;         // For LIMIT orders

    @Column(name = "stop_price", precision = 19, scale = 8)
    private BigDecimal stopPrice;          // For STOP orders

    @Column(name = "filled_qty", precision = 19, scale = 8)
    private BigDecimal filledQuantity = BigDecimal.ZERO;

    @Column(name = "avg_fill_price", precision = 19, scale = 8)
    private BigDecimal averageFillPrice;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;            // NEW, PARTIAL, FILLED, CANCELLED, REJECTED

    @Version
    private Long version;                  // Optimistic lock
}
```

---

## 2. Order Lifecycle & State Machine

```
                    ┌─── REJECTED
                    │
NEW ──→ PENDING ──→ PARTIAL_FILL ──→ FILLED
          │              │
          └──→ CANCELLED ←┘
                  │
             EXPIRED
```

```java
public enum OrderStatus {
    NEW,             // Just created, not yet validated
    PENDING,         // Validated, waiting for execution
    PARTIAL_FILL,    // Partially executed
    FILLED,          // Fully executed
    CANCELLED,       // Cancelled by user
    REJECTED,        // Rejected by system (insufficient funds, market closed)
    EXPIRED;         // Time-in-force expired

    private static final Map<OrderStatus, Set<OrderStatus>> TRANSITIONS = Map.of(
        NEW,           Set.of(PENDING, REJECTED),
        PENDING,       Set.of(PARTIAL_FILL, FILLED, CANCELLED, EXPIRED),
        PARTIAL_FILL,  Set.of(FILLED, CANCELLED),
        FILLED,        Set.of(),         // Terminal
        CANCELLED,     Set.of(),         // Terminal
        REJECTED,      Set.of(),         // Terminal
        EXPIRED,       Set.of()          // Terminal
    );

    public boolean canTransitionTo(OrderStatus target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
```

---

## 3. Pre-Trade Validation (Risk Management)

```java
@Service
public class PreTradeRiskService {

    /**
     * Validate order BEFORE sending to market.
     * Reject if any risk check fails.
     */
    public void validate(TradeOrder order, Account account) {
        List<String> violations = new ArrayList<>();

        // 1. Buying power check
        BigDecimal requiredFunds = calculateRequiredFunds(order);
        if (requiredFunds.compareTo(account.getBuyingPower()) > 0) {
            violations.add(String.format(
                "Insufficient buying power: required=%s, available=%s",
                requiredFunds, account.getBuyingPower()
            ));
        }

        // 2. Position limit check
        BigDecimal currentPosition = positionRepo.getQuantity(account.getId(), order.getSymbol());
        BigDecimal newPosition = order.getSide() == BUY
            ? currentPosition.add(order.getQuantity())
            : currentPosition.subtract(order.getQuantity());

        if (newPosition.abs().compareTo(account.getMaxPositionSize()) > 0) {
            violations.add("Exceeds maximum position size");
        }

        // 3. Short selling check
        if (order.getSide() == SELL && newPosition.compareTo(BigDecimal.ZERO) < 0) {
            if (!account.isShortSellingEnabled()) {
                violations.add("Short selling not enabled on account");
            }
        }

        // 4. Price reasonableness (fat finger check)
        BigDecimal lastPrice = marketDataService.getLastPrice(order.getSymbol());
        if (order.getLimitPrice() != null && lastPrice != null) {
            BigDecimal deviation = order.getLimitPrice().subtract(lastPrice)
                .divide(lastPrice, 4, RoundingMode.HALF_UP)
                .abs();
            if (deviation.compareTo(new BigDecimal("0.10")) > 0) { // >10% deviation
                violations.add(String.format(
                    "Price deviates >10%% from last trade: limit=%s, last=%s",
                    order.getLimitPrice(), lastPrice
                ));
            }
        }

        // 5. Market hours check
        if (!marketCalendar.isMarketOpen(order.getSymbol())) {
            if (order.getType() == MARKET) {
                violations.add("Market orders not accepted outside trading hours");
            }
        }

        // 6. Daily loss limit
        BigDecimal dailyPnL = pnlService.getDailyPnL(account.getId());
        if (dailyPnL.compareTo(account.getDailyLossLimit().negate()) <= 0) {
            violations.add("Daily loss limit reached");
        }

        if (!violations.isEmpty()) {
            throw new OrderRejectedException(order.getId(), violations);
        }
    }

    private BigDecimal calculateRequiredFunds(TradeOrder order) {
        BigDecimal price = order.getLimitPrice() != null
            ? order.getLimitPrice()
            : marketDataService.getLastPrice(order.getSymbol());
        return price.multiply(order.getQuantity());
    }
}
```

---

## 4. Position Management

```java
@Entity
@Table(name = "positions", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"account_id", "symbol"})
})
public class Position {
    @Id
    private Long id;

    private Long accountId;
    private String symbol;

    @Column(precision = 19, scale = 8)
    private BigDecimal quantity;           // Current holding

    @Column(name = "avg_cost", precision = 19, scale = 8)
    private BigDecimal averageCost;        // Average purchase price

    @Column(name = "realized_pnl", precision = 19, scale = 4)
    private BigDecimal realizedPnL = BigDecimal.ZERO;

    @Version
    private Long version;
}

@Service
public class PositionService {

    /**
     * Update position after a fill.
     * Calculates weighted average cost on buys.
     * Calculates realized P&L on sells.
     */
    @Transactional
    @Retryable(value = OptimisticLockException.class, maxAttempts = 3)
    public void applyFill(Fill fill) {
        Position position = positionRepo
            .findByAccountIdAndSymbol(fill.getAccountId(), fill.getSymbol())
            .orElseGet(() -> createEmptyPosition(fill.getAccountId(), fill.getSymbol()));

        if (fill.getSide() == BUY) {
            // Weighted average cost
            BigDecimal totalCost = position.getAverageCost()
                .multiply(position.getQuantity())
                .add(fill.getPrice().multiply(fill.getQuantity()));
            BigDecimal newQty = position.getQuantity().add(fill.getQuantity());

            position.setQuantity(newQty);
            position.setAverageCost(totalCost.divide(newQty, 8, RoundingMode.HALF_UP));

        } else { // SELL
            // Realized P&L = (sell price - avg cost) x quantity
            BigDecimal pnl = fill.getPrice().subtract(position.getAverageCost())
                .multiply(fill.getQuantity());
            position.setRealizedPnL(position.getRealizedPnL().add(pnl));
            position.setQuantity(position.getQuantity().subtract(fill.getQuantity()));
        }

        positionRepo.save(position);
    }
}
```

---

## 5. Market Data Handling

```java
/**
 * Real-time market data.
 * Key consideration: data must be processed IN ORDER.
 */
@Service
public class MarketDataService {

    // In-memory cache for latest prices (ConcurrentHashMap for thread safety)
    private final ConcurrentHashMap<String, Quote> latestQuotes = new ConcurrentHashMap<>();

    /**
     * Process incoming market data tick.
     * Must handle: out-of-order data, duplicates, stale data.
     */
    public void onQuote(Quote quote) {
        latestQuotes.merge(quote.getSymbol(), quote, (existing, incoming) -> {
            // Only update if newer (handle out-of-order)
            if (incoming.getTimestamp().isAfter(existing.getTimestamp())) {
                return incoming;
            }
            return existing;
        });

        // Check for stop/trigger orders
        stopOrderService.checkTriggers(quote.getSymbol(), quote.getPrice());
    }

    public BigDecimal getLastPrice(String symbol) {
        Quote quote = latestQuotes.get(symbol);
        if (quote == null) {
            throw new NoMarketDataException(symbol);
        }
        // Check staleness
        if (quote.getTimestamp().isBefore(Instant.now().minus(Duration.ofMinutes(5)))) {
            log.warn("Stale market data for symbol={}, age={}",
                symbol, Duration.between(quote.getTimestamp(), Instant.now()));
        }
        return quote.getPrice();
    }
}
```

---

## Checklist

- [ ] Order validated pre-trade (buying power, position limits, fat finger)
- [ ] State machine enforces valid order transitions
- [ ] Optimistic locking on positions and orders
- [ ] Market data staleness detection
- [ ] Idempotent order submission (clientOrderId)
- [ ] P&L calculated correctly (FIFO/weighted average)
- [ ] Market hours enforced
- [ ] Daily loss limits checked
- [ ] Fills processed in correct order

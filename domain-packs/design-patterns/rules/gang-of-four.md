# Design Patterns - Gang of Four trong Java thực tế

> Không cần biết hết 23 patterns. Biết 10 patterns dưới đây = đủ pass mọi interview.

---

## 1. Strategy Pattern (HAY HỎI NHẤT)

**Khi nào**: Có nhiều cách xử lý cùng 1 việc, muốn swap runtime.

```java
// Interface
public interface PaymentProcessor {
    PaymentResult process(Payment payment);
    boolean supports(PaymentMethod method);
}

// Implementations
@Component
public class StripeProcessor implements PaymentProcessor {
    public PaymentResult process(Payment payment) { /* Stripe API */ }
    public boolean supports(PaymentMethod m) { return m == PaymentMethod.CARD; }
}

@Component
public class ACHProcessor implements PaymentProcessor {
    public PaymentResult process(Payment payment) { /* ACH network */ }
    public boolean supports(PaymentMethod m) { return m == PaymentMethod.ACH; }
}

// Usage: Spring auto-injects all implementations
@Service
@RequiredArgsConstructor
public class PaymentService {
    private final List<PaymentProcessor> processors;

    public PaymentResult pay(Payment payment) {
        return processors.stream()
            .filter(p -> p.supports(payment.getMethod()))
            .findFirst()
            .orElseThrow(() -> new UnsupportedPaymentMethodException(payment.getMethod()))
            .process(payment);
    }
}
// Thêm CryptoProcessor → chỉ cần tạo class mới, KHÔNG sửa PaymentService
```

---

## 2. Factory Pattern

**Khi nào**: Tạo objects dựa trên điều kiện, ẩn logic creation.

```java
// Factory
@Component
public class NotificationFactory {

    private final Map<NotificationType, NotificationSender> senders;

    public NotificationFactory(List<NotificationSender> senderList) {
        this.senders = senderList.stream()
            .collect(Collectors.toMap(NotificationSender::getType, s -> s));
    }

    public NotificationSender getSender(NotificationType type) {
        return Optional.ofNullable(senders.get(type))
            .orElseThrow(() -> new IllegalArgumentException("No sender for: " + type));
    }
}

// Interface
public interface NotificationSender {
    void send(String recipient, String message);
    NotificationType getType();
}

// Implementations
@Component
public class EmailSender implements NotificationSender {
    public void send(String to, String msg) { /* SMTP */ }
    public NotificationType getType() { return NotificationType.EMAIL; }
}

@Component
public class SmsSender implements NotificationSender {
    public void send(String to, String msg) { /* Twilio */ }
    public NotificationType getType() { return NotificationType.SMS; }
}
```

---

## 3. Observer Pattern (Event-Driven)

**Khi nào**: Decouple components, 1 event → nhiều handlers.

```java
// Event
public record OrderPlacedEvent(Long orderId, Long customerId, BigDecimal total) {}

// Publisher
@Service
@RequiredArgsConstructor
public class OrderService {
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public Order placeOrder(OrderRequest request) {
        Order order = createOrder(request);
        orderRepo.save(order);

        // Publish event - don't care who listens
        eventPublisher.publishEvent(new OrderPlacedEvent(
            order.getId(), order.getCustomerId(), order.getTotal()
        ));

        return order;
    }
}

// Listeners (independent, can be added without modifying OrderService)
@Component
public class InventoryListener {
    @EventListener
    public void onOrderPlaced(OrderPlacedEvent event) {
        inventoryService.deductStock(event.orderId());
    }
}

@Component
public class NotificationListener {
    @EventListener
    @Async  // Non-blocking
    public void onOrderPlaced(OrderPlacedEvent event) {
        emailService.sendOrderConfirmation(event.customerId());
    }
}

@Component
public class AnalyticsListener {
    @EventListener
    @Async
    public void onOrderPlaced(OrderPlacedEvent event) {
        analyticsService.trackPurchase(event.total());
    }
}
```

---

## 4. Builder Pattern

**Khi nào**: Object có nhiều fields, nhiều optional, construction phức tạp.

```java
// Lombok @Builder (thực tế dùng nhiều nhất)
@Data
@Builder
public class SearchQuery {
    private String keyword;
    private String category;
    @Builder.Default
    private int page = 1;
    @Builder.Default
    private int size = 20;
    private SortOrder sort;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private List<String> tags;
}

// Usage
SearchQuery query = SearchQuery.builder()
    .keyword("laptop")
    .category("electronics")
    .minPrice(new BigDecimal("500"))
    .maxPrice(new BigDecimal("2000"))
    .sort(SortOrder.PRICE_ASC)
    .build();
```

---

## 5. Template Method

**Khi nào**: Quy trình giống nhau, chỉ khác 1-2 bước.

```java
// Template
public abstract class AbstractDataImporter<T> {

    // Template method - defines the algorithm
    public final ImportResult importData(InputStream input) {
        List<T> raw = parse(input);             // Step 1: Parse
        List<T> valid = validate(raw);           // Step 2: Validate
        List<T> transformed = transform(valid);  // Step 3: Transform
        int saved = save(transformed);           // Step 4: Save
        return new ImportResult(raw.size(), valid.size(), saved);
    }

    protected abstract List<T> parse(InputStream input);          // Override this
    protected abstract List<T> validate(List<T> items);           // Override this
    protected List<T> transform(List<T> items) { return items; }  // Optional override
    protected abstract int save(List<T> items);                   // Override this
}

// Concrete
@Component
public class CustomerCsvImporter extends AbstractDataImporter<Customer> {
    protected List<Customer> parse(InputStream input) { /* CSV parsing */ }
    protected List<Customer> validate(List<Customer> items) { /* Validation */ }
    protected int save(List<Customer> items) { /* Batch save */ }
}

@Component
public class ProductJsonImporter extends AbstractDataImporter<Product> {
    protected List<Product> parse(InputStream input) { /* JSON parsing */ }
    protected List<Product> validate(List<Product> items) { /* Validation */ }
    protected int save(List<Product> items) { /* Batch save */ }
}
```

---

## 6. Decorator Pattern

**Khi nào**: Thêm behavior mà không sửa code gốc.

```java
// Base interface
public interface PricingService {
    Money calculatePrice(Product product, Customer customer);
}

// Base implementation
@Component
@Primary
public class BasePricingService implements PricingService {
    public Money calculatePrice(Product product, Customer customer) {
        return product.getBasePrice();
    }
}

// Decorators
@Component
public class DiscountPricingDecorator implements PricingService {
    private final PricingService delegate;

    public Money calculatePrice(Product product, Customer customer) {
        Money basePrice = delegate.calculatePrice(product, customer);
        Discount discount = discountRepo.findActiveDiscount(product, customer);
        return discount != null ? discount.apply(basePrice) : basePrice;
    }
}

@Component
public class TaxPricingDecorator implements PricingService {
    private final PricingService delegate;

    public Money calculatePrice(Product product, Customer customer) {
        Money priceBeforeTax = delegate.calculatePrice(product, customer);
        BigDecimal taxRate = taxService.getRate(customer.getAddress());
        return priceBeforeTax.multiply(BigDecimal.ONE.add(taxRate));
    }
}

// Chain: Base → Discount → Tax
```

---

## 7. Adapter Pattern

**Khi nào**: Kết nối 2 interface không tương thích.

```java
// Our internal interface
public interface PaymentGateway {
    ChargeResult charge(ChargeRequest request);
    RefundResult refund(String transactionId, Money amount);
}

// External Stripe SDK (different interface)
// StripeApi.createPaymentIntent(amount, currency, paymentMethod)

// Adapter
@Component
public class StripeGatewayAdapter implements PaymentGateway {

    private final StripeClient stripeClient;

    @Override
    public ChargeResult charge(ChargeRequest request) {
        // Adapt our interface → Stripe interface
        PaymentIntent intent = stripeClient.paymentIntents().create(
            PaymentIntentCreateParams.builder()
                .setAmount(request.getAmount().toMinorUnits())
                .setCurrency(request.getCurrency().getCode())
                .setPaymentMethod(request.getTokenId())
                .setConfirm(true)
                .build()
        );
        // Adapt Stripe response → our interface
        return new ChargeResult(intent.getId(), mapStatus(intent.getStatus()));
    }
}
```

---

## 8. Singleton (Spring Bean)

```java
// In Spring, beans are Singleton by default
@Service  // Singleton scope
public class ConfigService {
    // One instance shared across the application
}

// When you need non-singleton:
@Component
@Scope("prototype")  // New instance each time
public class RequestContext { }
```

---

## 9. Chain of Responsibility

**Khi nào**: Request qua nhiều handler, mỗi handler quyết định xử lý hoặc pass.

```java
// Spring Security Filter Chain là ví dụ hoàn hảo

// Custom validation chain
public interface OrderValidator {
    void validate(Order order);
    int getOrder(); // Execution order
}

@Component
public class StockValidator implements OrderValidator {
    public void validate(Order order) {
        if (!inventoryService.hasStock(order.getItems())) {
            throw new OutOfStockException(order.getId());
        }
    }
    public int getOrder() { return 1; }
}

@Component
public class FraudValidator implements OrderValidator {
    public void validate(Order order) {
        if (fraudService.isSuspicious(order)) {
            throw new FraudDetectedException(order.getId());
        }
    }
    public int getOrder() { return 2; }
}

@Component
public class CreditValidator implements OrderValidator {
    public void validate(Order order) {
        if (!creditService.hasCredit(order.getCustomerId(), order.getTotal())) {
            throw new InsufficientCreditException(order.getCustomerId());
        }
    }
    public int getOrder() { return 3; }
}

// Chain executor
@Service
public class OrderValidationChain {
    private final List<OrderValidator> validators;

    public OrderValidationChain(List<OrderValidator> validators) {
        this.validators = validators.stream()
            .sorted(Comparator.comparingInt(OrderValidator::getOrder))
            .toList();
    }

    public void validateOrder(Order order) {
        validators.forEach(v -> v.validate(order));
    }
}
```

---

## 10. State Pattern (State Machine)

**Khi nào**: Object behavior thay đổi theo state.

```java
// Xem transaction-safety.md và trading-system.md
// State machine pattern đã cover chi tiết ở đó

// Key point cho interview:
// - Define valid transitions explicitly
// - Reject invalid transitions with clear error
// - Publish events on state change
// - Audit log every transition
```

---

## Cách trả lời interview: "Bạn biết design patterns nào?"

> "Tôi dùng patterns dựa trên vấn đề cần giải quyết, không phải áp patterns vào code:
>
> - **Strategy** khi có nhiều algorithm cần swap: payment processors, pricing rules
> - **Observer/Event-driven** khi cần decouple: order placed → inventory, notification, analytics
> - **Factory** khi object creation phức tạp: different notification channels
> - **Builder** cho objects nhiều parameters: search queries, configurations
> - **Template Method** khi quy trình giống nhau, chỉ khác details: data importers
>
> Trong Spring Boot, nhiều patterns built-in: DI = Strategy, Event Publisher = Observer, Bean scope = Singleton/Prototype."

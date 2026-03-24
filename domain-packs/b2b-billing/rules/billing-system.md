# B2B Billing System Patterns

> B2B billing: complex pricing, contracts, invoicing, revenue recognition.
> Sai invoice = mất khách hàng. Late invoice = cash flow problem.

---

## 1. Pricing Models

### Common B2B Pricing

```java
public enum PricingModel {
    FLAT_RATE,           // $99/month fixed
    PER_SEAT,            // $15/user/month
    USAGE_BASED,         // $0.01 per API call
    TIERED,              // 0-1000: $0.01, 1001-10000: $0.008, 10000+: $0.005
    VOLUME,              // All units priced at tier reached
    HYBRID               // Base fee + usage
}
```

### Price Calculation Engine

```java
@Service
public class PricingEngine {

    /**
     * Calculate charge based on pricing model.
     * Handles all common B2B pricing patterns.
     */
    public Money calculateCharge(Subscription sub, UsageRecord usage) {
        return switch (sub.getPricingModel()) {
            case FLAT_RATE -> sub.getBasePrice();

            case PER_SEAT -> sub.getBasePrice()
                .multiply(sub.getSeatCount());

            case USAGE_BASED -> sub.getUnitPrice()
                .multiply(usage.getQuantity());

            case TIERED -> calculateTieredPrice(sub.getTiers(), usage.getQuantity());

            case VOLUME -> calculateVolumePrice(sub.getTiers(), usage.getQuantity());

            case HYBRID -> sub.getBasePrice()
                .add(sub.getUnitPrice().multiply(usage.getQuantity()));
        };
    }

    /**
     * Tiered pricing: each tier has its own price.
     * Example: 0-100 units at $1.00, 101-500 at $0.80, 500+ at $0.50
     *
     * For 600 units:
     *   100 x $1.00 = $100
     *   400 x $0.80 = $320
     *   100 x $0.50 = $50
     *   Total = $470
     */
    private Money calculateTieredPrice(List<PriceTier> tiers, BigDecimal quantity) {
        BigDecimal remaining = quantity;
        BigDecimal total = BigDecimal.ZERO;

        for (PriceTier tier : tiers) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;

            BigDecimal tierQty = tier.hasUpperLimit()
                ? remaining.min(tier.getUpperLimit().subtract(tier.getLowerLimit()))
                : remaining;

            total = total.add(tierQty.multiply(tier.getUnitPrice()));
            remaining = remaining.subtract(tierQty);
        }

        return Money.usd(total);
    }

    /**
     * Volume pricing: ALL units priced at the tier reached.
     * Example: 0-100 at $1.00, 101-500 at $0.80, 500+ at $0.50
     *
     * For 600 units:
     *   ALL 600 x $0.50 = $300 (uses the 500+ tier for all)
     */
    private Money calculateVolumePrice(List<PriceTier> tiers, BigDecimal quantity) {
        PriceTier applicableTier = tiers.stream()
            .filter(t -> quantity.compareTo(t.getLowerLimit()) >= 0)
            .reduce((a, b) -> b)  // Last matching tier
            .orElseThrow(() -> new PricingException("No applicable tier"));

        return Money.usd(quantity.multiply(applicableTier.getUnitPrice()));
    }
}
```

---

## 2. Subscription Lifecycle

```
TRIAL → ACTIVE → PAST_DUE → CANCELLED
                     ↓
                  SUSPENDED → ACTIVE (if paid)
                     ↓
                  CANCELLED
```

```java
@Entity
public class Subscription {
    @Id
    private Long id;
    private Long customerId;
    private Long planId;

    @Enumerated(EnumType.STRING)
    private SubscriptionStatus status;

    @Enumerated(EnumType.STRING)
    private PricingModel pricingModel;

    private LocalDate currentPeriodStart;
    private LocalDate currentPeriodEnd;
    private LocalDate trialEndsAt;
    private LocalDate cancelledAt;
    private LocalDate cancelEffectiveAt;    // Cancel at end of period

    private int seatCount;
    private BigDecimal basePrice;
    private BigDecimal unitPrice;

    @OneToMany
    private List<PriceTier> tiers;
}
```

### Billing Cycle

```java
@Service
public class BillingCycleService {

    /**
     * Monthly billing job.
     * Runs on the 1st of each month (or subscription anniversary).
     */
    @Scheduled(cron = "0 0 1 1 * *")  // 1 AM on 1st of month
    public void processMonthlybilling() {
        List<Subscription> activeSubs = subscriptionRepo
            .findByStatusAndCurrentPeriodEndBefore(ACTIVE, LocalDate.now());

        for (Subscription sub : activeSubs) {
            try {
                // 1. Collect usage for the period
                UsageRecord usage = usageService.aggregate(
                    sub.getId(),
                    sub.getCurrentPeriodStart(),
                    sub.getCurrentPeriodEnd()
                );

                // 2. Calculate charge
                Money charge = pricingEngine.calculateCharge(sub, usage);

                // 3. Create invoice
                Invoice invoice = invoiceService.create(sub, charge, usage);

                // 4. Attempt payment
                paymentService.chargeInvoice(invoice);

                // 5. Advance billing period
                sub.setCurrentPeriodStart(sub.getCurrentPeriodEnd());
                sub.setCurrentPeriodEnd(sub.getCurrentPeriodEnd().plusMonths(1));
                subscriptionRepo.save(sub);

            } catch (PaymentFailedException e) {
                handlePaymentFailure(sub, e);
            }
        }
    }

    private void handlePaymentFailure(Subscription sub, PaymentFailedException e) {
        sub.setStatus(SubscriptionStatus.PAST_DUE);
        subscriptionRepo.save(sub);

        // Dunning: retry schedule
        dunningService.schedule(sub.getId(), DunningSchedule.builder()
            .attempt1(LocalDate.now().plusDays(3))
            .attempt2(LocalDate.now().plusDays(7))
            .attempt3(LocalDate.now().plusDays(14))
            .suspendDate(LocalDate.now().plusDays(21))
            .cancelDate(LocalDate.now().plusDays(30))
            .build()
        );
    }
}
```

---

## 3. Invoice Generation

```java
@Entity
public class Invoice {
    @Id
    private Long id;

    @Column(unique = true)
    private String invoiceNumber;          // INV-2024-000123

    private Long customerId;
    private Long subscriptionId;

    @Enumerated(EnumType.STRING)
    private InvoiceStatus status;          // DRAFT, OPEN, PAID, VOID, UNCOLLECTIBLE

    private LocalDate periodStart;
    private LocalDate periodEnd;
    private LocalDate dueDate;

    @Column(precision = 19, scale = 4)
    private BigDecimal subtotal;

    @Column(precision = 19, scale = 4)
    private BigDecimal taxAmount;

    @Column(precision = 19, scale = 4)
    private BigDecimal total;

    @Column(precision = 19, scale = 4)
    private BigDecimal amountPaid;

    @Column(precision = 19, scale = 4)
    private BigDecimal amountDue;

    @OneToMany(cascade = CascadeType.ALL)
    private List<InvoiceLineItem> lineItems;
}

@Entity
public class InvoiceLineItem {
    @Id
    private Long id;

    private String description;
    private BigDecimal quantity;
    private BigDecimal unitPrice;
    private BigDecimal amount;             // quantity x unitPrice
    private String period;                 // "Jan 1 - Jan 31, 2024"
}
```

---

## 4. Usage Metering

```java
/**
 * Record usage events for usage-based billing.
 * Must be idempotent - same event ID should not count twice.
 */
@Service
public class UsageMeteringService {

    /**
     * Record a usage event (e.g., API call, storage GB, compute hours).
     */
    @Transactional
    public void recordUsage(UsageEvent event) {
        // Idempotent: skip if already recorded
        if (usageEventRepo.existsByEventId(event.getEventId())) {
            log.debug("Duplicate usage event ignored: {}", event.getEventId());
            return;
        }

        usageEventRepo.save(UsageRecord.builder()
            .eventId(event.getEventId())
            .subscriptionId(event.getSubscriptionId())
            .metric(event.getMetric())          // "api_calls", "storage_gb"
            .quantity(event.getQuantity())
            .timestamp(event.getTimestamp())
            .build()
        );
    }

    /**
     * Aggregate usage for billing period.
     */
    public UsageSummary aggregate(Long subscriptionId, LocalDate from, LocalDate to) {
        Map<String, BigDecimal> totals = usageEventRepo
            .sumByMetric(subscriptionId, from.atStartOfDay(), to.atStartOfDay());

        return new UsageSummary(subscriptionId, from, to, totals);
    }
}
```

---

## 5. Proration (Thay đổi plan giữa cycle)

```java
@Service
public class ProrationService {

    /**
     * Calculate prorated charge when changing plan mid-cycle.
     *
     * Example:
     * - Current plan: $100/month, 20 days used out of 30
     * - New plan: $200/month, 10 days remaining
     *
     * Credit for unused current: $100 x (10/30) = -$33.33
     * Charge for new plan remainder: $200 x (10/30) = +$66.67
     * Net proration: $33.34
     */
    public Money calculateProration(Subscription sub, Plan newPlan, LocalDate changeDate) {
        long totalDays = ChronoUnit.DAYS.between(sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd());
        long remainingDays = ChronoUnit.DAYS.between(changeDate, sub.getCurrentPeriodEnd());

        // Credit for unused portion of current plan
        BigDecimal unusedRatio = BigDecimal.valueOf(remainingDays)
            .divide(BigDecimal.valueOf(totalDays), 6, RoundingMode.HALF_UP);

        Money credit = sub.getBasePrice().multiply(unusedRatio).negate();

        // Charge for remaining portion of new plan
        Money charge = Money.of(newPlan.getPrice()).multiply(unusedRatio);

        return credit.add(charge).rounded();
    }
}
```

---

## Checklist

- [ ] Pricing engine tested with all models (flat, tiered, volume, hybrid)
- [ ] Invoice numbers are sequential and unique
- [ ] Usage metering is idempotent (eventId dedup)
- [ ] Proration calculated correctly on plan changes
- [ ] Dunning process for failed payments
- [ ] Tax calculation integrated
- [ ] Revenue recognition rules followed (ASC 606)
- [ ] Credit notes for refunds/adjustments

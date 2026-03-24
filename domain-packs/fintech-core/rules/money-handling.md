# Money Handling Standards (CRITICAL)

> Sai 1 cent = sai hàng triệu đô khi scale. Đây là rule KHÔNG BAO GIỜ được phá.

## Rule #1: KHÔNG BAO GIỜ dùng float/double cho tiền

```java
// ❌ CHẾT NGƯỜI - KHÔNG BAO GIỜ
double price = 19.99;
double total = price * 3; // = 59.96999999999999 ← SAI!

float balance = 1000000.12f; // = 1000000.1 ← MẤT TIỀN!

// ✅ ĐÚNG - LUÔN LUÔN
BigDecimal price = new BigDecimal("19.99");
BigDecimal total = price.multiply(BigDecimal.valueOf(3)); // = 59.97 ← CHÍNH XÁC

// ✅ Hoặc dùng Long (cents/minor units)
long priceInCents = 1999L;
long totalInCents = priceInCents * 3; // = 5997 = $59.97
```

## Rule #2: Quy ước precision & rounding

```java
// Định nghĩa constants
public final class MoneyConstants {
    public static final int CURRENCY_SCALE = 2;          // USD, EUR
    public static final int CRYPTO_SCALE = 8;            // BTC
    public static final int RATE_SCALE = 6;              // Exchange rates
    public static final int INTERNAL_SCALE = 4;          // Internal calculations
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;
}

// Khi tính toán: dùng precision cao hơn, round ở bước cuối
BigDecimal subtotal = items.stream()
    .map(i -> i.getPrice().multiply(BigDecimal.valueOf(i.getQty())))
    .reduce(BigDecimal.ZERO, BigDecimal::add);

BigDecimal tax = subtotal.multiply(taxRate)
    .setScale(INTERNAL_SCALE, ROUNDING);     // 4 decimal trong tính toán

BigDecimal total = subtotal.add(tax)
    .setScale(CURRENCY_SCALE, ROUNDING);      // 2 decimal ở output cuối
```

## Rule #3: Money Value Object

```java
/**
 * Immutable Money object - dùng thay vì BigDecimal trần.
 * Đảm bảo currency luôn đi kèm amount.
 */
@Embeddable
@Value
public class Money {
    @Column(precision = 19, scale = 4)
    BigDecimal amount;

    @Enumerated(EnumType.STRING)
    Currency currency;

    public static Money of(String amount, Currency currency) {
        return new Money(new BigDecimal(amount), currency);
    }

    public static Money usd(String amount) {
        return of(amount, Currency.USD);
    }

    public Money add(Money other) {
        assertSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money multiply(int quantity) {
        return new Money(amount.multiply(BigDecimal.valueOf(quantity)), currency);
    }

    /**
     * Round to currency's minor unit (2 for USD, 0 for JPY)
     */
    public Money rounded() {
        int scale = currency.getDefaultFractionDigits();
        return new Money(amount.setScale(scale, RoundingMode.HALF_UP), currency);
    }

    private void assertSameCurrency(Money other) {
        if (!this.currency.equals(other.currency)) {
            throw new CurrencyMismatchException(this.currency, other.currency);
        }
    }
}
```

## Rule #4: Database storage

```sql
-- LUÔN dùng DECIMAL, KHÔNG BAO GIỜ FLOAT/DOUBLE
CREATE TABLE transactions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    amount DECIMAL(19, 4) NOT NULL,        -- 19 digits, 4 decimal
    currency VARCHAR(3) NOT NULL,           -- ISO 4217: USD, EUR, VND
    -- ...
);

-- Cho exchange rates: precision cao hơn
CREATE TABLE exchange_rates (
    from_currency VARCHAR(3) NOT NULL,
    to_currency VARCHAR(3) NOT NULL,
    rate DECIMAL(19, 8) NOT NULL,           -- 8 decimal cho rate
    effective_date DATE NOT NULL
);
```

## Rule #5: API: Tiền luôn là string, kèm currency

```json
// ❌ SAI - number có thể mất precision
{ "amount": 19.99, "total": 1000000.12 }

// ✅ ĐÚNG - string giữ chính xác
{
  "amount": "19.99",
  "currency": "USD",
  "formatted": "$19.99"
}

// ✅ Hoặc minor units (cents) - Stripe style
{
  "amount": 1999,
  "currency": "usd"
}
```

## Checklist mỗi khi touch code liên quan tiền

- [ ] Không có float/double cho monetary values
- [ ] BigDecimal khởi tạo bằng String, không phải double
- [ ] Rounding mode explicit (HALF_UP)
- [ ] Currency luôn đi kèm amount
- [ ] API trả về amount dạng string hoặc minor units
- [ ] DB column là DECIMAL(19,4) hoặc lớn hơn
- [ ] Unit test với edge cases: 0.1 + 0.2, large amounts, negative

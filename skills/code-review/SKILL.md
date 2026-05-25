# Skill: Code Review

Review code với banking-specific standards — không chỉ clean code mà còn correctness, security, và financial safety.

## Trigger

```
/code-review PaymentService.java
/code-review src/payment/
/code-review [paste code]
```

## Review Levels

### Level 1: Critical (Block MR)

Lỗi phải fix trước khi merge — không thương lượng:

```
MONEY HANDLING
❌ float/double dùng cho monetary values
❌ BigDecimal khởi tạo bằng double literal: new BigDecimal(19.99)
❌ Rounding mode không explicit
❌ Currency không đi kèm amount

SECURITY
❌ Card number / PAN log ra console
❌ SQL injection (string concatenation trong query)
❌ Hardcoded credentials / API keys
❌ Sensitive data trong exception message
❌ Missing authentication/authorization check

FINANCIAL SAFETY
❌ Payment API không có idempotency
❌ Balance update không có optimistic/pessimistic locking
❌ External call trong transaction (network call bên trong @Transactional)
❌ Missing audit log cho financial operations
```

### Level 2: Major (Strongly Recommend Fix)

```
CORRECTNESS
⚠️ Race condition trong concurrent updates
⚠️ Missing null check cho required fields
⚠️ Exception swallowed (catch block empty hoặc chỉ log)
⚠️ Transaction boundary sai (quá rộng hoặc quá hẹp)

RELIABILITY
⚠️ External API call không có timeout
⚠️ Retry logic không idempotent
⚠️ Missing circuit breaker cho external dependencies

TESTING
⚠️ Business logic không có unit test
⚠️ Happy path only — không test error cases
⚠️ Test dùng float cho amount assertion
```

### Level 3: Minor (Suggestion)

```
CODE QUALITY
💡 Method quá dài (> 30 lines) → extract method
💡 Magic number → named constant
💡 Comment giải thích "what" thay vì "why"
💡 Variable name không rõ ràng

PERFORMANCE
💡 N+1 query trong loop
💡 Missing index cho frequent query column
💡 Unnecessary eager loading
```

## Workflow

### 1. Quick Scan (2 phút)
- Đọc class name, method signatures
- Identify: loại code gì? Payment? Config? Utility?
- Set context: domain rules nào áp dụng?

### 2. Critical Path Review
- Trace happy path từ đầu đến cuối
- Check từng bước: input validation → business logic → DB → response
- Identify side effects (email, webhook, event publish)

### 3. Failure Mode Analysis
- Nếu DB call fail → xảy ra gì?
- Nếu external API timeout → xảy ra gì?
- Nếu concurrent request → race condition?
- Nếu duplicate request → idempotent không?

### 4. Security Pass
- Authentication: endpoint này cần auth chưa?
- Authorization: user này có quyền với resource này không?
- Input validation: XSS, injection, size limit?
- Sensitive data: log, response, error message?

### 5. Generate Review Comments

## Output Template

```markdown
## Code Review: `PaymentService.java`

### 🔴 Critical (Must Fix)

**[Line 47] Float dùng cho tiền**
```java
// ❌ Current
double amount = request.getAmount();

// ✅ Fix
BigDecimal amount = request.getAmount(); // BigDecimal từ request
```
**Lý do**: Float/double mất precision. Sai 1 cent × 1M txn = $10K lost.

---

**[Line 89] Payment API thiếu idempotency**
```java
// ❌ Current — duplicate charge nếu client retry
@PostMapping("/payments")
public PaymentResult createPayment(@RequestBody PaymentRequest req) { ... }

// ✅ Fix
@PostMapping("/payments")
public PaymentResult createPayment(
    @RequestHeader("Idempotency-Key") String idempotencyKey,
    @RequestBody PaymentRequest req) { ... }
```

---

### 🟡 Major (Recommend Fix)

**[Line 112] External call trong @Transactional**
```java
// ⚠️ Current — nếu gateway call fail, transaction rollback
// nhưng nếu gateway đã charge thì tiền mất
@Transactional
public void processPayment(...) {
    repository.save(payment);
    gatewayClient.charge(...); // ← NGUY HIỂM
}

// ✅ Fix — tách thành 2 bước, dùng Saga pattern
```
**Lý do**: Network call trong transaction gây long transaction, connection exhaustion, và inconsistent state.

---

### 🔵 Minor (Suggestion)

**[Line 34] Magic number**
```java
// 💡 Current
if (amount.compareTo(new BigDecimal("500000000")) > 0)

// 💡 Better
private static final BigDecimal MAX_TRANSFER_LIMIT = new BigDecimal("500000000");
if (amount.compareTo(MAX_TRANSFER_LIMIT) > 0)
```

---

### ✅ Good Practices Spotted
- Proper use of `@Version` for optimistic locking (line 23)
- Audit log on all state changes (line 67, 78, 95)
- Explicit RoundingMode.HALF_UP (line 51)

---

**Summary**: 2 critical issues phải fix. 1 major nên fix. 1 minor optional.
```

## Banking-Specific Checklist

Khi review code banking/payment:

```
MONEY
[ ] Không có float/double cho monetary values
[ ] BigDecimal constructor dùng String
[ ] RoundingMode explicit
[ ] Currency đi kèm amount
[ ] DB column là DECIMAL, không FLOAT

TRANSACTION SAFETY
[ ] Payment API có Idempotency-Key
[ ] Balance update có lock (optimistic hoặc pessimistic)
[ ] Không có external call trong @Transactional
[ ] Compensation logic cho distributed transaction

SECURITY
[ ] Không log card/PAN/CVV
[ ] Không log account password/PIN
[ ] Auth check ở mọi endpoint
[ ] Input validation đầy đủ

AUDIT
[ ] Log mọi financial operation
[ ] Log có: user, action, resource, timestamp, IP
[ ] Audit log immutable (không update/delete)
```

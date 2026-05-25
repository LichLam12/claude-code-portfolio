# Skill: Bug Investigation

Điều tra bug có cấu trúc — từ symptom đến root cause, impact assessment, và fix plan. Đặc biệt phù hợp với financial system bugs.

## Trigger

```
/bug-investigation "Payment processed twice for user 12345"
/bug-investigation PROJ-9876
/bug-investigation [paste error log / stack trace]
```

## Workflow

### 1. Triage nhanh (< 5 phút)

**Severity classification:**

| Severity | Mô tả | SLA |
|----------|-------|-----|
| P1 - Critical | Mất tiền, system down, data corruption | Fix ngay, < 2h |
| P2 - High | Feature chính broken, nhiều user bị ảnh hưởng | < 4h |
| P3 - Medium | Bug nhưng có workaround | < 24h |
| P4 - Low | Minor issue, cosmetic | Next sprint |

**Banking P1 indicators:**
- "charged twice", "double debit", "wrong amount"
- "balance incorrect", "missing transaction"
- "unauthorized access", "data breach"
- System-wide payment failure

### 2. Information Gathering

```bash
# Timeline: khi nào bắt đầu xảy ra?
git log --since="2 days ago" --oneline -- src/payment/

# Deploy history — có deploy nào gần đây không?
git log --tags --simplify-by-decoration --pretty="format:%d %H %s"

# Error logs
grep -n "ERROR\|Exception" application.log | grep "PaymentService"

# Affected scope
grep -r "processPayment\|chargeCard" src/ --include="*.java"
```

### 3. Reproduce

Tìm cách reproduce TRƯỚC khi fix:
- Điều kiện trigger?
- Consistently hay intermittent?
- Specific user/account/amount hay tất cả?
- Specific environment (prod only? staging cũng có?)

### 4. Root Cause Analysis — 5 Whys

```
Bug: User bị charge 2 lần

Why 1: Có 2 payment records trong DB?
→ Vì có 2 request vào DB cùng lúc

Why 2: Tại sao có 2 request?
→ Vì client timeout → retry → 2 requests

Why 3: Tại sao server xử lý cả 2?
→ Vì không check idempotency

Why 4: Tại sao không có idempotency?
→ Vì khi implement không biết pattern này

Why 5: Tại sao không catch trong code review?
→ Vì không có banking-specific review checklist

Root Cause: Missing idempotency check + thiếu review checklist
Fix: Add idempotency + add rule vào review checklist
```

### 5. Impact Assessment

```markdown
### Affected Users
- Identify: query DB để biết bao nhiêu user bị ảnh hưởng
- Time range: từ khi nào đến khi nào
- Amount: tổng tiền bị affected

### Data Integrity Check
- Có bao nhiêu duplicate transactions?
- Balance có bị sai không?
- Ledger có balance không?

### Downstream Impact
- Reconciliation bị ảnh hưởng không?
- Report/statement có sai không?
- Partner/third-party cần thông báo không?
```

### 6. Fix Plan

```markdown
### Immediate Mitigation (nếu P1)
- [ ] Stop-gap: tắt feature / rate limit / block affected flow
- [ ] Prevent further damage

### Data Fix (nếu cần)
- [ ] Script hoàn tiền cho affected users
- [ ] Reverse duplicate transactions
- [ ] Recalculate balances

### Code Fix
- [ ] Root cause fix (code change)
- [ ] Add test case cover scenario này
- [ ] Update review checklist

### Post-fix Verification
- [ ] Verify không còn duplicate
- [ ] Balance check sau fix
- [ ] Monitor 24h sau deploy
```

## Output Template

```markdown
## 🐛 Bug Investigation: [Title]

**Severity**: P1 Critical | P2 High | P3 Medium
**Reported**: [date/time]
**Investigator**: [name]

---

### Symptoms
[Mô tả những gì user thấy, error message, log snippet]

### Timeline
- `[time]` First occurrence detected
- `[time]` Deploy: [commit hash] — potential trigger?
- `[time]` Alert triggered / user report received
- `[time]` Investigation started

### Root Cause
[Kết quả 5-Whys analysis]

**Code location**: `PaymentService.java:89` — missing idempotency check

```java
// ❌ Problematic code
public PaymentResult processPayment(PaymentRequest req) {
    // No idempotency check!
    return gateway.charge(req);
}
```

### Impact
- **Users affected**: X users (query: `SELECT COUNT(DISTINCT user_id)...`)
- **Amount affected**: $X,XXX (total duplicate charges)
- **Time range**: [start] → [end] (X hours)

### Fix

**Immediate**: [mitigation steps]

**Code fix**:
```java
// ✅ Fixed
public PaymentResult processPayment(String idempotencyKey, PaymentRequest req) {
    return idempotencyService.executeOnce(idempotencyKey,
        () -> gateway.charge(req));
}
```

**Data fix**: SQL script để reverse X duplicate transactions

### Prevention
- [ ] Add idempotency check (code fix)
- [ ] Add test: concurrent duplicate requests
- [ ] Add to code review checklist: "Payment APIs must have Idempotency-Key"
- [ ] Post-mortem scheduled: [date]

### Verification
- [ ] No new duplicates in last 1h
- [ ] Balance check: sum(debits) = sum(credits)
- [ ] Affected users notified
```

## Financial Bug Special Checklist

```
TRƯỚC KHI FIX:
[ ] Tính toán chính xác scope: bao nhiêu user, bao nhiêu tiền
[ ] Backup data trước khi chạy fix script
[ ] Fix script có idempotent không? (chạy 2 lần không gây hại)
[ ] Test fix script trên staging với prod data dump

SAU KHI FIX:
[ ] Double-entry ledger balanced không?
[ ] Reconciliation report clean không?
[ ] Affected users nhận được thông báo?
[ ] Post-mortem document?
```

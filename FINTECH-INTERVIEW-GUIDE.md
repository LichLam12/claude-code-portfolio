# Fintech Interview Guide - Kiến thức domain chuyên sâu

> Hướng dẫn cho phỏng vấn các vị trí: Backend Engineer tại fintech, banking, trading, B2B SaaS.

---

## Bản đồ kiến thức Domain

```
FINTECH DOMAIN KNOWLEDGE
│
├── 💰 Money Handling (CORE - phải biết)
│   ├── BigDecimal vs float/double
│   ├── Rounding strategies
│   ├── Currency handling
│   └── Minor units (cents)
│
├── 🔒 Transaction Safety (CORE - phải biết)
│   ├── Idempotency
│   ├── Double-entry bookkeeping
│   ├── Optimistic locking
│   ├── Saga pattern
│   └── State machines
│
├── 🛡️ Compliance & Security (CORE - phải biết)
│   ├── PCI-DSS (card data)
│   ├── PII handling
│   ├── Audit trails
│   ├── AML (anti-money laundering)
│   └── SOX (segregation of duties)
│
├── 📊 Event Sourcing & Reconciliation
│   ├── Event log as source of truth
│   ├── Balance rebuild from events
│   ├── Daily reconciliation
│   └── Discrepancy handling
│
├── 🏦 Banking-Specific
│   ├── ACH flow & return codes
│   ├── Wire transfers
│   ├── Card auth/capture
│   ├── Webhook handling
│   └── Retry & dead letter queue
│
├── 📈 Trading-Specific
│   ├── Order types (market, limit, stop)
│   ├── Order lifecycle & state machine
│   ├── Pre-trade risk checks
│   ├── Position management & P&L
│   └── Market data handling
│
└── 💼 B2B Billing-Specific
    ├── Pricing models (tiered, volume, usage)
    ├── Subscription lifecycle
    ├── Invoice generation
    ├── Usage metering
    └── Proration
```

---

## Câu hỏi phỏng vấn & cách trả lời

### LEVEL 1: Kiến thức cơ bản (Junior → Mid)

---

**Q: Tại sao không dùng float/double cho tiền?**

> Float/double dùng IEEE 754 binary floating point, không thể biểu diễn chính xác số thập phân. Ví dụ `0.1 + 0.2 = 0.30000000000000004`. Trong finance, sai 1 cent trên hàng triệu giao dịch tích lũy thành khoản lớn.
>
> Giải pháp: Dùng BigDecimal với String constructor, hoặc Long (minor units/cents). Database dùng DECIMAL(19,4). API trả về string hoặc integer cents.

---

**Q: Idempotency là gì? Tại sao quan trọng trong payment?**

> Idempotency = gọi API nhiều lần cho cùng kết quả như gọi 1 lần. Quan trọng vì:
> - Network timeout → client retry → server nhận 2 lần → KHÔNG ĐƯỢC charge 2 lần
> - Implementation: Client gửi `Idempotency-Key` header. Server check key trong DB. Nếu đã xử lý, trả cached result. Nếu chưa, xử lý và lưu result.
> - TTL: 24-72 giờ để tránh DB phình to.

---

**Q: Double-entry bookkeeping là gì?**

> Mỗi giao dịch tài chính tạo ít nhất 2 bản ghi: 1 debit + 1 credit. Tổng debit luôn = tổng credit.
>
> Ví dụ: Transfer $100 từ A sang B:
> - Debit Account A: $100 (tiền ra)
> - Credit Account B: $100 (tiền vào)
>
> Lợi ích: Self-balancing (detect lỗi ngay), complete audit trail, regulatory compliance.

---

### LEVEL 2: Thiết kế hệ thống (Mid → Senior)

---

**Q: Thiết kế payment processing system. Cần những gì?**

> Architecture:
> 1. **API Gateway** - Rate limiting, auth, idempotency-key validation
> 2. **Payment Service** - Orchestrate payment flow (saga)
> 3. **Ledger Service** - Double-entry bookkeeping, event sourcing
> 4. **Gateway Adapter** - Abstract Stripe/ACH/Wire differences
> 5. **Webhook Handler** - Idempotent, signature verification
> 6. **Reconciliation Job** - Daily 3-way recon (our DB, gateway, bank)
> 7. **Notification Service** - Payment status updates
>
> Key decisions:
> - Event sourcing cho ledger (immutable, auditable)
> - Saga pattern cho distributed flow (reserve → charge → confirm)
> - Optimistic locking cho balance updates
> - Dead letter queue cho failed events

---

**Q: Làm sao handle payment failure và retry?**

> 1. **Immediate retry**: Chỉ cho transient errors (network timeout, 5xx)
> 2. **Scheduled retry**: Exponential backoff (1h → 4h → 24h)
> 3. **Max retries**: 3 lần, sau đó → Dead Letter Queue
> 4. **Dead Letter Queue**: Manual investigation + alert ops team
> 5. **Idempotency**: Mỗi retry dùng CÙNG idempotency key → safe
>
> Dunning process cho subscription:
> - Day 0: Payment fails → status = PAST_DUE
> - Day 3: Retry 1
> - Day 7: Retry 2 + email notification
> - Day 14: Retry 3 + warning email
> - Day 21: Suspend service
> - Day 30: Cancel subscription

---

**Q: Event sourcing vs traditional CRUD cho financial data?**

> CRUD: Update balance = $800. Không biết tại sao.
> Event sourcing: Log mọi event (deposit, withdraw, fee). Balance = replay events.
>
> Tradeoff:
> | | CRUD | Event Sourcing |
> |--|------|---------------|
> | Read performance | Fast (direct query) | Slower (replay or materialized view) |
> | Audit trail | Need separate log | Built-in |
> | Debug | Harder (state only) | Easy (replay events) |
> | Storage | Less | More |
> | Complexity | Simple | More complex |
>
> Finance chọn Event Sourcing vì audit trail là bắt buộc, và ability to rebuild state rất valuable khi investigate discrepancies.

---

### LEVEL 3: Deep dive (Senior → Staff)

---

**Q: Giải thích reconciliation process. Handle discrepancies thế nào?**

> Three-way reconciliation: Our DB ↔ Payment Gateway ↔ Bank Statement
>
> Process:
> 1. Pull data từ 3 sources cho cùng time period
> 2. Match records bằng external reference ID
> 3. Classify discrepancies:
>    - **Missing in gateway**: Có trong DB, không có ở gateway → investigate (failed submission?)
>    - **Missing in our DB**: Gateway có, ta không → missing webhook? create record
>    - **Amount mismatch**: Cả 2 có nhưng số khác → FX rate? fee? partial refund?
>    - **Status mismatch**: We say PAID, gateway says PENDING → timing? webhook missed?
>
> Resolution:
> - Auto-resolve: Timing differences (wait and re-check)
> - Semi-auto: Create adjustment entries
> - Manual: Alert ops team for investigation
>
> SLA: Discrepancies > $100 phải resolve trong 24h. All discrepancies resolve trong 5 business days.

---

**Q: Distributed transaction trong microservices - Saga vs 2PC?**

> 2PC (Two-Phase Commit):
> - Coordinator asks all participants: "Can you commit?" → All say yes → "Commit"
> - Problem: Blocking, single point of failure, doesn't work across services/networks
>
> Saga:
> - Each step has a compensating action
> - On failure: execute compensations in reverse order
> - Two styles: Choreography (events) vs Orchestration (coordinator)
>
> Finance chọn Orchestration Saga vì:
> - Explicit flow control (dễ debug, audit)
> - Central place to see saga status
> - Easier to add compensation logic
> - Compensations PHẢI idempotent (có thể chạy nhiều lần)
>
> Edge case: Compensation fails → Alert, manual intervention, reconciliation sẽ catch

---

**Q: Tiered pricing vs Volume pricing khác nhau thế nào?**

> Ví dụ: Tier 1: 0-100 units @ $1.00, Tier 2: 101-500 @ $0.80, Tier 3: 500+ @ $0.50
>
> Customer dùng 600 units:
>
> **Tiered** (mỗi tier tính riêng):
> - 100 × $1.00 = $100
> - 400 × $0.80 = $320
> - 100 × $0.50 = $50
> - **Total = $470**
>
> **Volume** (tất cả tính theo tier cuối):
> - 600 × $0.50 = **$300**
>
> Volume pricing đơn giản hơn, khuyến khích dùng nhiều. Tiered pricing predictable hơn cho revenue.

---

## Skills Mapping cho từng domain

### Ứng tuyển vị trí Payment/Banking

```
MUST KNOW:
├── money-handling.md              ← BigDecimal, rounding, currency
├── transaction-safety.md          ← Idempotency, double-entry, saga
├── compliance-security.md         ← PCI-DSS, PII, audit
├── payment-processing.md          ← ACH, wire, card, webhooks
└── event-sourcing-reconciliation.md ← Recon, state machine

GOOD TO KNOW:
├── billing-system.md              ← Subscription, invoicing
└── api-design.md                  ← REST standards
```

### Ứng tuyển vị trí Trading/Investment

```
MUST KNOW:
├── money-handling.md              ← Precision CRITICAL (8 decimal cho crypto)
├── trading-system.md              ← Orders, positions, P&L, risk
├── transaction-safety.md          ← Locking, state machines
└── event-sourcing-reconciliation.md ← Trade event log

GOOD TO KNOW:
├── compliance-security.md         ← Regulatory
└── Real-time systems              ← Low latency, market data
```

### Ứng tuyển vị trí B2B SaaS/Billing

```
MUST KNOW:
├── money-handling.md              ← Pricing calculations
├── billing-system.md              ← Subscription, metering, proration
├── transaction-safety.md          ← Idempotency for metering
└── api-design.md                  ← REST API cho billing

GOOD TO KNOW:
├── payment-processing.md          ← Card/ACH for collection
└── compliance-security.md         ← Revenue recognition (ASC 606)
```

---

## Demo phỏng vấn: Cách show skills

### Demo 1: "Implement idempotent payment endpoint"

```bash
claude
> /implement Create an idempotent payment API endpoint that:
> - Accepts Idempotency-Key header
> - Stores result for dedup
> - Uses double-entry ledger
> - Has proper error handling
```

→ Show AI implement đúng patterns, có idempotency, double-entry, audit trail.

### Demo 2: "Review this payment code"

```bash
> /review PaymentService.java
```

→ Show AI catch float for money, missing idempotency, PCI violations.

### Demo 3: "Design a billing system"

```bash
> /design Usage-based billing with tiered pricing
```

→ Show AI generate design doc với Mermaid diagrams, data model, API.

---

## Tổng kết: 5 điều interviewer muốn nghe

1. **"Tôi biết financial data cần handle khác"** → BigDecimal, encryption, audit
2. **"Tôi hiểu failure modes"** → Retry, idempotency, compensation, dead letter
3. **"Tôi biết compliance requirements"** → PCI-DSS, SOX, AML, audit trail
4. **"Tôi thiết kế cho correctness"** → Event sourcing, reconciliation, state machine
5. **"Tôi có tooling support"** → AI-assisted development với domain-specific rules

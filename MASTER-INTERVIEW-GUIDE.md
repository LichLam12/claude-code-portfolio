# Master Interview Guide - Backend/Fintech Engineer

> Tài liệu tổng hợp giúp pass phỏng vấn từ Junior đến Staff level.
> Tất cả domains, tất cả levels, tất cả scenarios.

---

## Bản đồ tổng thể

```
INTERVIEW TOPICS
│
├── 📐 System Design (40% weight ở Senior+)
│   ├── Scalability patterns
│   ├── Database design
│   ├── Caching strategies
│   ├── Message queues
│   └── Back-of-envelope math
│
├── 💻 Coding & Architecture (30%)
│   ├── Clean Code / SOLID
│   ├── Design Patterns (GoF)
│   ├── Spring Boot mastery
│   ├── API design
│   └── Testing strategies
│
├── 🏦 Domain Knowledge (20%)
│   ├── Fintech / Banking
│   ├── E-commerce
│   ├── Trading
│   ├── B2B SaaS
│   └── Healthcare / Crypto
│
├── 🤝 Behavioral (10%)
│   ├── Leadership
│   ├── Conflict resolution
│   ├── Technical decision making
│   └── Cross-team collaboration
│
└── 🤖 AI/Tooling (Bonus - differentiator)
    ├── Claude Code workflow
    ├── AI-assisted development
    └── Prompt engineering
```

---

## PHẦN 1: System Design Questions

### Framework trả lời (MỖI câu system design)

```
1. CLARIFY (2 phút)
   - Functional requirements? (user stories)
   - Non-functional? (latency, availability, consistency)
   - Scale? (users, QPS, data volume)
   - Constraints? (budget, team, timeline)

2. ESTIMATE (3 phút)
   - DAU → QPS (peak = 3x average)
   - Storage per record × records/day × retention
   - Bandwidth = QPS × response size
   - Cache size = working set × overhead

3. HIGH-LEVEL DESIGN (10 phút)
   - Draw components: Client → LB → API → Service → DB
   - Identify bottlenecks
   - Choose DB type (SQL vs NoSQL)

4. DEEP DIVE (15 phút)
   - Pick 2-3 critical components
   - Discuss trade-offs
   - Show domain knowledge

5. WRAP UP (5 phút)
   - Monitoring & alerting
   - Failure scenarios
   - Future improvements
```

### Top 10 System Design Questions

| # | Question | Key Components | Domain Pack |
|---|----------|---------------|-------------|
| 1 | Design a Payment System | Idempotency, ledger, recon | `fintech-core/` + `banking/` |
| 2 | Design an Order System | State machine, inventory, saga | `ecommerce/` |
| 3 | Design a Rate Limiter | Token bucket, Redis, sliding window | `system-design/` |
| 4 | Design a Notification System | Pub/Sub, priority queue, templates | `realtime/` |
| 5 | Design a Chat System | WebSocket, message queue, presence | `realtime/` |
| 6 | Design a Trading Platform | Order matching, risk, market data | `stock-trading/` |
| 7 | Design a Billing System | Subscription, metering, invoicing | `b2b-billing/` |
| 8 | Design a URL Shortener | Hash, base62, cache, analytics | `system-design/` |
| 9 | Design a Search System | Elasticsearch, indexing, ranking | `ecommerce/` |
| 10 | Design a CI/CD Pipeline | Build, test, deploy, rollback | `devops-sre/` |

---

## PHẦN 2: Coding & Architecture

### Design Patterns phải biết

| Pattern | Ví dụ trong Spring Boot | Khi nào dùng |
|---------|------------------------|-------------|
| **Strategy** | Multiple payment processors | Swap algorithms at runtime |
| **Factory** | Create different notification types | Object creation logic |
| **Observer** | Spring Event, Kafka consumers | Decouple producer/consumer |
| **Builder** | DTO construction, QueryBuilder | Complex object creation |
| **Decorator** | Filter chain, caching wrapper | Add behavior dynamically |
| **Template Method** | AbstractService, Spring JDBC | Define skeleton, override steps |
| **Singleton** | Spring beans (default scope) | Shared resource |
| **Adapter** | Payment gateway adapter | Interface compatibility |
| **Facade** | Service layer over complex subsystem | Simplify interface |
| **Repository** | Spring Data JPA | Data access abstraction |

### SOLID trong thực tế

```java
// S - Single Responsibility
// OrderService chỉ xử lý order logic
// PaymentService chỉ xử lý payment logic
// NotificationService chỉ xử lý notification
// KHÔNG có GodService làm mọi thứ

// O - Open/Closed
// Thêm payment method mới = tạo class mới implement PaymentProcessor
// KHÔNG sửa code cũ
interface PaymentProcessor {
    PaymentResult process(Payment payment);
}
class StripeProcessor implements PaymentProcessor { ... }
class ACHProcessor implements PaymentProcessor { ... }
// Thêm: class CryptoProcessor implements PaymentProcessor { ... }

// L - Liskov Substitution
// Subclass phải thay thế được parent mà không break logic
// SquareRectangle problem: Square extends Rectangle → SAI

// I - Interface Segregation
// Tách interface lớn thành nhỏ
interface Readable { Order findById(Long id); }
interface Writable { Order save(Order order); }
// KHÔNG: interface OrderDAO extends CRUD, Search, Export, Import { ... }

// D - Dependency Inversion
// Depend on abstraction, not implementation
class OrderService {
    private final PaymentProcessor processor;  // Interface, not StripeProcessor
    // Constructor injection
}
```

### Spring Boot phải biết

| Topic | Junior | Mid | Senior |
|-------|--------|-----|--------|
| Bean lifecycle | ✅ | ✅ | ✅ |
| DI (Constructor) | ✅ | ✅ | ✅ |
| @Transactional | | ✅ | ✅ |
| AOP | | ✅ | ✅ |
| Security Config | | ✅ | ✅ |
| Custom AutoConfig | | | ✅ |
| Reactive (WebFlux) | | | ✅ |
| Testing (@SpringBootTest, @MockBean) | ✅ | ✅ | ✅ |
| Profiles & ConfigProperties | | ✅ | ✅ |
| Actuator & Metrics | | | ✅ |

---

## PHẦN 3: Domain Knowledge Quick Reference

### Fintech Core (MUST for any fintech role)

```
BigDecimal cho tiền, KHÔNG float/double
Idempotency key trên mọi mutation
Double-entry: debit = credit LUÔN
Event sourcing cho audit trail
Reconciliation daily
PCI-DSS: KHÔNG lưu card number
PII: encrypt at rest, mask in logs
State machine cho transaction status
Saga pattern cho distributed txns
```

### Banking

```
ACH: async, 2-3 ngày settle, có return codes (R01 NSF, R02 Closed...)
Wire: same day, khó reverse, $15-50/txn
Card: authorize → capture (2 bước)
Webhook: verify signature, idempotent, log everything
Retry: exponential backoff, max 3, dead letter queue
```

### Trading

```
Order types: Market, Limit, Stop, Stop-Limit
Pre-trade: buying power, position limit, fat finger check
Position P&L: (sell price - avg cost) × qty
Market data: handle out-of-order, staleness detection
Settlement: T+1 (stocks), T+0 (crypto)
```

### E-commerce

```
Inventory: reserve on checkout, deduct on payment confirmed
Cart: Redis for guests, DB for logged-in
Pricing: coupon stacking order matters!
Order: state machine with cancel/return/refund flows
Search: Elasticsearch, faceted search
```

### B2B Billing

```
Tiered: mỗi tier giá riêng (100@$1 + 400@$0.80 + 100@$0.50 = $470)
Volume: tất cả theo tier cuối (600@$0.50 = $300)
Proration: thay đổi plan giữa cycle → credit + charge
Usage metering: idempotent event recording
Dunning: retry schedule khi payment fail
Revenue recognition: ASC 606
```

---

## PHẦN 4: Behavioral Questions

### STAR Framework

```
S - Situation: Bối cảnh, context
T - Task: Nhiệm vụ, mục tiêu
A - Action: Bạn đã LÀM gì (cụ thể)
R - Result: Kết quả (có số liệu càng tốt)
```

### Top Behavioral Questions

**Q: "Tell me about a time you had to make a difficult technical decision"**

> **S**: Đang migrate từ monolith sang microservices, team tranh cãi nên dùng Saga Orchestration hay Choreography cho payment flow.
>
> **T**: Tôi là tech lead, cần quyết định approach và thuyết phục team.
>
> **A**: Tôi tạo decision matrix so sánh cả 2 dựa trên: complexity, debuggability, error handling, team familiarity. Tổ chức 30-phút spike cho mỗi approach. Sau đó present trade-offs cho team.
>
> **R**: Chọn Orchestration vì dễ debug và trace. Payment success rate tăng từ 97% lên 99.5% sau migration do centralized error handling tốt hơn.

---

**Q: "How do you handle disagreements with team members?"**

> **S**: Senior dev muốn dùng MongoDB cho financial data, tôi cho rằng phải dùng PostgreSQL.
>
> **T**: Cần align team mà không tạo conflict.
>
> **A**: Thay vì nói "MongoDB sai", tôi list ra requirements: ACID transactions, relational queries, audit trail. Rồi hỏi "MongoDB giải quyết những requirements này thế nào?". Cũng acknowledge strengths của MongoDB (flexible schema cho một số use cases).
>
> **R**: Team đồng ý PostgreSQL cho financial data, MongoDB cho activity logs. Cả 2 đều happy vì solution objective.

---

**Q: "Tell me about a production incident you handled"**

> **S**: 2 AM alert: payment processing stuck, $50K in pending transactions.
>
> **T**: Restore service ASAP, identify root cause.
>
> **A**:
> 1. Immediate: Checked dashboards → DB connection pool exhausted
> 2. Mitigation: Increased pool size, restarted affected pods
> 3. Root cause: Long-running query from new feature holding connections
> 4. Fix: Added query timeout, optimized index, added connection pool monitoring
> 5. Post-mortem: Documented timeline, wrote runbook, added load test
>
> **R**: Service restored in 15 minutes. Added automated alerting for connection pool usage. No financial loss due to idempotent retry mechanism.

---

**Q: "How do you mentor junior developers?"**

> **S**: Mới join team, 2 junior devs struggling với code quality.
>
> **T**: Improve code quality mà không micromanage.
>
> **A**:
> 1. Setup AI-assisted code review (Claude Code) với domain-specific rules
> 2. Pair programming 2 sessions/week trên real tasks
> 3. Tạo shared checklist cho common patterns
> 4. Review PRs với explanations, không chỉ "fix this"
>
> **R**: PR review comments giảm 60% trong 3 tháng. 1 junior promoted lên mid sau 6 tháng.

---

## PHẦN 5: AI/Tooling Differentiator

### Cách nói về AI-assisted development

> "Tôi đã xây dựng một enterprise-grade AI development workflow gồm:
>
> - **8 specialized agents**: Mỗi agent chuyên 1 domain (architect, developer, reviewer, documenter)
> - **Orchestrator pattern**: Phân tích task → lên kế hoạch → delegate → review. Giống technical lead management.
> - **Domain-specific rules**: AI enforce coding standards tự động (API design, error handling, security)
> - **Spec-Driven Development**: 3-phase workflow (Specify → Design → Verify) với formal acceptance criteria
> - **MCP integration**: Kết nối AI với JIRA, memory system, browser automation
>
> Kết quả: Productivity tăng, code consistency improve, onboarding team member mới nhanh hơn vì AI enforce standards."

### Trả lời "AI sẽ thay thế developer?"

> "AI là force multiplier, không phải replacement. Giống như IDE không thay thế developer.
>
> AI giỏi: Boilerplate code, pattern matching, documentation, repetitive tasks.
> Human vẫn cần: Architecture decisions, business understanding, edge case reasoning, code review judgment.
>
> Người biết leverage AI effectively sẽ thay thế người không biết dùng AI."

---

## PHẦN 6: Salary Negotiation Tips

### Research trước khi negotiate

```
Sources:
- levels.fyi (best for tech companies)
- Glassdoor
- Blind (anonymous tech forum)
- LinkedIn salary insights
```

### Framework

```
1. NEVER give number first
   "I'd love to learn more about the role and compensation range"

2. When they give a number:
   "Thank you. Based on my experience with [specific domain], I was
    targeting [10-20% higher]. I bring [specific value]."

3. Leverage unique skills:
   - "I have production experience with financial systems (BigDecimal, PCI, audit trails)"
   - "I've built AI-assisted development workflows that improve team productivity"
   - "I have cross-domain experience: trading + banking + B2B billing"

4. Get competing offers if possible
```

---

## Quick Prep by Interview Type

### Phone Screen (30 min)
- Focus: CLAUDE-CODE-KNOWLEDGE.md (AI tooling story)
- Focus: FINTECH-INTERVIEW-GUIDE.md Level 1 questions
- Be concise, show enthusiasm

### Technical Round 1: Coding (60 min)
- Focus: Clean code, SOLID, design patterns
- Domain rules: `api-design.md`, `error-handling.md`
- Practice: LeetCode medium (HashMap, BFS/DFS, sliding window)

### Technical Round 2: System Design (60 min)
- Focus: `system-design/` domain pack
- Practice: Pick 3 system design questions, whiteboard each
- Know your numbers: QPS, storage, latency

### Domain Round: Fintech (45-60 min)
- Focus: `fintech-core/`, `banking/`, relevant domain pack
- Know: BigDecimal, idempotency, double-entry, reconciliation
- Be ready for "how would you handle [edge case]?"

### Behavioral Round (45 min)
- Prepare 5 STAR stories
- Focus: technical leadership, incident handling, mentoring
- Show: growth mindset, ownership, collaboration

### Culture Fit / Hiring Manager (30 min)
- Why this company?
- Why leaving current role?
- Where do you see yourself in 3 years?
- What's your management style? (for senior+)

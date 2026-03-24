# Tối ưu Token khi dùng Claude Code

> Token = tiền. Mỗi message gửi đi đều tốn token. Tối ưu token = tiết kiệm chi phí + response nhanh hơn.

---

## 1. Hiểu cách Claude Code tính token

```
Mỗi lần bạn gửi message, Claude nhận:

┌──────────────────────────────────────┐
│ System Prompt (rules, agents)    ~2K │  ← Luôn có, mỗi message
│ CLAUDE.md                      ~500  │  ← Luôn có, mỗi message
│ Conversation History         ~5-50K  │  ← Tăng dần theo conversation
│ Tool Results (file content)  ~1-20K  │  ← Mỗi file đọc/search
│ Your Message                  ~100   │  ← Prompt của bạn
├──────────────────────────────────────┤
│ TOTAL INPUT               ~10-70K   │
│ OUTPUT (Claude response)   ~1-5K    │
└──────────────────────────────────────┘
```

**Vấn đề**: Conversation dài = context window đầy = tốn token + chậm + mất context cũ.

---

## 2. Chiến lược tối ưu

### 2.1. CLAUDE.md: Ngắn gọn, súc tích

**Sai** (tốn token mỗi message):
```markdown
# Project Overview
This is a comprehensive order management system built with
Java 17 and Spring Boot 3.1. The system handles all aspects
of order processing including creation, payment, fulfillment...
(200 dòng mô tả chi tiết)
```

**Đúng** (tiết kiệm):
```markdown
# Order Management
- Java 17, Spring Boot 3.1, MySQL 8, Redis, Kafka
- Modules: order-api, order-common, order-model
- Constructor injection, DTOs only, BigDecimal for money
```

> **Rule**: CLAUDE.md < 200 dòng. Mỗi dòng thừa = tốn token x mọi message.

---

### 2.2. Rules: Chỉ load khi cần

**Vấn đề**: Mọi rule trong `~/.claude/rules/` đều load MỌI conversation.

**Giải pháp**: Chỉ giữ rules thật sự cần thiết:

```
~/.claude/rules/
├── anti-hallucination.md    ← ✅ Luôn cần (nhỏ, ~50 dòng)
├── api-design.md            ← ❓ Chỉ cần khi làm API
├── database-migrations.md   ← ❓ Chỉ cần khi làm DB
└── error-handling.md        ← ❓ Chỉ cần khi code
```

**Tip**: Nếu rule dài > 100 dòng, cân nhắc:
- Rút gọn thành checklist ngắn trong rule
- Đặt chi tiết vào file riêng, chỉ reference trong rule

---

### 2.3. Conversation: Bắt đầu mới khi xong task

**Token tăng cấp số nhân theo conversation length:**

```
Message 1:  Input ~10K tokens  → $0.01
Message 5:  Input ~30K tokens  → $0.03
Message 10: Input ~60K tokens  → $0.06
Message 20: Input ~100K tokens → $0.10
```

**Best practices:**
- **1 task = 1 conversation** - Xong task thì `/clear` hoặc mở conversation mới
- **Không chat linh tinh** - Mỗi message đều tốn token
- **Nói rõ yêu cầu ngay lần đầu** - Tránh qua lại clarify

---

### 2.4. File Reading: Đọc đúng phần cần

**Sai** (tốn token):
```
"Đọc file OrderService.java cho tôi"
→ Claude đọc toàn bộ 500 dòng = ~2K tokens
```

**Đúng** (tiết kiệm):
```
"Đọc method processPayment trong OrderService.java"
→ Claude đọc ~50 dòng = ~200 tokens
```

**Tips:**
- Chỉ đọc files cần thiết
- Chỉ rõ dòng/method cần xem
- Dùng Grep thay vì đọc toàn bộ file

---

### 2.5. Agent/Subagent: Cô lập context

**Subagent = conversation riêng biệt** → Không làm phình context chính.

```
Main conversation:
├── "Implement payment retry"
│   → Spawn @feature-developer subagent
│   → Subagent có context riêng
│   → Trả về kết quả ngắn gọn
│   → Main context KHÔNG bị phình
```

**Khi nào dùng subagent:**
- Task cần đọc nhiều file (> 5 files)
- Task cần search rộng
- Parallel tasks (nhiều agent cùng lúc)

**Khi nào KHÔNG dùng subagent:**
- Task đơn giản (sửa 1 file)
- Cần context từ conversation trước

---

### 2.6. Search: Grep trước, Read sau

**Sai** (đọc 10 files để tìm 1 method):
```
Read file1.java → không có
Read file2.java → không có
Read file3.java → tìm thấy!
= 3 lần đọc file = ~6K tokens
```

**Đúng** (search trước):
```
Grep "processPayment" → tìm thấy trong file3.java:45
Read file3.java dòng 40-60 → done
= 1 search + 1 partial read = ~500 tokens
```

---

### 2.7. Prompt: Ngắn gọn, cụ thể

**Sai** (prompt dài, mơ hồ):
```
"Tôi đang gặp vấn đề với payment service, nó không hoạt động
đúng khi customer có nhiều orders và payment method là ACH,
bạn có thể giúp tôi debug không? Tôi nghĩ vấn đề có thể
liên quan đến transaction handling hoặc có thể là..."
```

**Đúng** (ngắn, cụ thể):
```
"Fix: ACH payment fails for customers with 5+ orders.
Error in PaymentService.processACH() line 123.
Expected: payment processes successfully."
```

---

### 2.8. Output: Yêu cầu format gọn

**Thêm vào prompt** khi cần response ngắn:
```
"Trả lời ngắn gọn, không giải thích thêm"
"Chỉ show code changes, không summary"
"Output format: file:line → change"
```

---

## 3. MCP Memory: Search trước, Load sau

Nếu dùng memory MCP server (như lofty-mem):

```
Bước 1: Search summary (~80 tokens)
  → mcp__memory__search("payment retry")
  → Kết quả: 3 observations, mỗi cái ~30 tokens

Bước 2: Chỉ load chi tiết khi cần (~400 tokens)
  → mcp__memory__get_observation("obs-123")
  → Full content: ~400 tokens
```

**Không nên**: Load tất cả observations mỗi conversation start.

---

## 4. Bảng so sánh chi phí

| Hành động | Token estimate | Chi phí ~$ |
|-----------|---------------|------------|
| Gửi 1 message (conversation ngắn) | ~10K input + 1K output | $0.01 |
| Gửi 1 message (conversation dài) | ~80K input + 2K output | $0.08 |
| Đọc 1 file lớn (500 dòng) | ~2K | $0.002 |
| Đọc 1 file nhỏ (50 dòng) | ~200 | $0.0002 |
| Grep search | ~500 | $0.0005 |
| Subagent (isolated task) | ~20K total | $0.02 |
| CLAUDE.md mỗi message | ~500 (nếu ngắn) | $0.0005 |
| Rules mỗi message (full bộ 6) | ~3K | $0.003 |

> Giá ước tính dựa trên Claude Opus pricing. Sonnet rẻ hơn ~5x.

---

## 5. Model Selection: Chọn model đúng

| Task | Model | Lý do |
|------|-------|-------|
| Code review, architecture | **Opus** | Cần suy luận sâu |
| Implement feature | **Opus** hoặc **Sonnet** | Tùy complexity |
| Simple edits, formatting | **Sonnet** | Rẻ hơn, đủ dùng |
| Commit messages | **Sonnet** hoặc **Haiku** | Task đơn giản |
| Bulk file operations | **Haiku** | Rẻ nhất, nhanh nhất |

**Cách switch trong Claude Code:**
```bash
# Trong settings.json
{ "model": "opus[1m]" }     # Opus với 1M context
{ "model": "sonnet" }       # Sonnet (rẻ hơn ~5x)

# Hoặc trong conversation
/model sonnet               # Switch tạm thời
```

**Agent-level**: Mỗi agent có thể dùng model khác nhau:
```yaml
# agents/memory-curator.md
---
model: "claude-sonnet-4-20250514"   # Dùng Sonnet cho task nhẹ
---

# agents/solution-architect.md
---
model: "claude-opus-4-5"            # Dùng Opus cho task nặng
---
```

---

## 6. Checklist tối ưu hàng ngày

- [ ] CLAUDE.md < 200 dòng
- [ ] Bắt đầu conversation mới cho mỗi task
- [ ] Prompt ngắn, cụ thể, có file:line reference
- [ ] Grep trước khi Read
- [ ] Dùng subagent cho task đọc nhiều file
- [ ] Chọn model phù hợp (Opus cho phức tạp, Sonnet cho đơn giản)
- [ ] Không chat linh tinh trong work conversation
- [ ] Yêu cầu output format gọn khi không cần giải thích

---

## 7. So sánh: Conversation ngắn vs dài

```
Conversation 5 messages:
  Total input tokens: ~100K
  Total output tokens: ~10K
  Cost: ~$0.15

Conversation 20 messages (cùng task):
  Total input tokens: ~800K    ← 8x nhiều hơn!
  Total output tokens: ~30K
  Cost: ~$1.00                 ← 6.7x đắt hơn!
```

**Takeaway**: Giải quyết task trong ít message nhất có thể.
Prompt rõ ràng lần đầu = ít round-trip = tiết kiệm nhiều.

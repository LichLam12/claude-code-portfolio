# Skill: Read Jira Ticket

Phân tích Jira ticket → breakdown task rõ ràng, estimate sơ bộ, và danh sách câu hỏi cần làm rõ trước khi code.

## Trigger

```
/read-jira-ticket PROJ-1234
/read-jira-ticket https://jira.company.com/browse/PROJ-1234
/read-jira-ticket [paste nội dung ticket]
```

## Workflow

### 1. Parse Ticket
- Title, description, acceptance criteria
- Priority, story points (nếu có)
- Reporter, assignee, sprint
- Linked tickets (blocks / blocked by / relates to)

### 2. Phân tích kỹ thuật
- Xác định **affected services / modules** dựa trên domain keyword
- Xác định **loại ticket**: Feature / Bug / Tech Debt / Spike / Sub-task
- Đọc AC (Acceptance Criteria) → list ra **test scenarios**
- Detect **rủi ro**: missing AC, unclear scope, external dependencies

### 3. Breakdown thành Sub-tasks

Chia theo layer chuẩn backend:

```
[ ] 1. DB schema / migration (nếu có thay đổi data model)
[ ] 2. Domain model / Entity
[ ] 3. Repository layer
[ ] 4. Service / Business logic
[ ] 5. API endpoint (Controller)
[ ] 6. Unit tests
[ ] 7. Integration tests
[ ] 8. API documentation (OpenAPI)
[ ] 9. Migration script (nếu cần)
```

### 4. Estimate

| Task | Estimate | Ghi chú |
|------|----------|---------|
| DB migration | Xh | |
| Service layer | Xh | |
| API + tests | Xh | |
| **Total** | **Xh** | **~X ngày** |

### 5. Clarifying Questions

Liệt kê những gì chưa rõ TRƯỚC khi bắt đầu code:
- Business logic edge cases chưa được định nghĩa
- Performance requirements (SLA, throughput)
- Error handling behavior
- Rollback plan nếu fail

## Output Template

```markdown
## 🎫 [PROJ-1234] <Ticket Title>

**Type**: Feature | Bug | Tech Debt
**Priority**: P1 | P2 | P3
**Estimate**: ~X ngày

---

### Breakdown Tasks
- [ ] DB: thêm column `xxx` vào bảng `yyy`
- [ ] Entity: cập nhật `XxxEntity.java`
- [ ] Service: implement `XxxService#methodName()`
- [ ] API: POST /api/v1/xxx
- [ ] Tests: unit + integration cho XxxService
- [ ] Docs: cập nhật OpenAPI spec

### Acceptance Criteria → Test Scenarios
| AC | Test Case | Edge Case |
|----|-----------|-----------|
| AC1: ... | Happy path | Null input, empty list |
| AC2: ... | ... | ... |

### ❓ Clarifying Questions
1. Nếu user không có quyền → trả 403 hay 404?
2. Amount limit là bao nhiêu? Có cần validate không?
3. Có cần backward compatible với mobile app cũ không?

### ⚠️ Risks
- External dependency: payment gateway API (cần mock trong test)
- DB migration cần test trên prod-like data volume
```

## Ví dụ thực tế (Banking)

**Ticket**: "Add spending limit per transaction for corporate accounts"

**Output**:
- Breakdown: 7 sub-tasks (schema, entity, service, validator, API, tests, docs)
- Key question: "Limit áp dụng per-card hay per-account? Daily reset hay rolling window?"
- Risk: "Cần backward compat — mobile app < v2.3 không gửi `corporateId` field"
- Estimate: 3 ngày dev + 0.5 ngày QA support

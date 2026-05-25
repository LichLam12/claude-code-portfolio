# Skill: Hotfix

Emergency workflow cho P1 bugs trong production — đặc biệt critical với banking/financial systems.

## Trigger

```
/hotfix "double charge happening in production"
/hotfix PROJ-9999 P1
/hotfix [describe the production incident]
```

## Nguyên tắc Hotfix Banking

> **"First, stop the bleeding. Then fix the wound."**
>
> Ưu tiên 1: Ngăn thiệt hại thêm (disable feature, rate limit)
> Ưu tiên 2: Fix data đã bị ảnh hưởng
> Ưu tiên 3: Fix code root cause
> KHÔNG vội vàng push code chưa tested lên production

## Workflow

### Phase 0: Assess (< 5 phút)

```
[ ] Confirm P1? Criteria: mất tiền / system down / data corruption
[ ] Notify: team lead, on-call, product owner
[ ] Start incident channel: #incident-YYYY-MM-DD-[description]
[ ] Timeline bắt đầu log
```

### Phase 1: Contain (< 15 phút)

Chặn thiệt hại thêm TRƯỚC KHI FIX:

```bash
# Option A: Feature flag — disable affected feature
curl -X PATCH /api/feature-flags/payment-v2 \
  -d '{"enabled": false}'

# Option B: Rate limiting — throttle xuống
# Cập nhật nginx/gateway config

# Option C: Maintenance mode cho affected endpoint
# Return 503 Service Unavailable với retry-after

# Option D: Block affected user/account nếu specific
UPDATE accounts SET status = 'SUSPENDED' WHERE id = ?
```

**Log mọi action với timestamp!**

### Phase 2: Diagnose (< 30 phút)

```bash
# 1. Xem recent deploys
git log --tags --simplify-by-decoration --pretty="%D %s %ai" | head -10

# 2. Error spike timing vs deploy timing
# → Correlate trong Grafana/DataDog

# 3. Scope của vấn đề
# Câu hỏi: Bao nhiêu users? Bao nhiêu tiền? Từ lúc nào?

# 4. Root cause hypothesis
# Thường là: code bug, config change, external service, data issue
```

### Phase 3: Fix (thời gian tùy complexity)

```bash
# 1. Tạo hotfix branch từ production tag (KHÔNG phải từ main nếu main đã có code mới)
git checkout -b hotfix/PROJ-9999-double-charge v2.3.1

# 2. Fix MINIMAL — chỉ fix vấn đề, không refactor, không cleanup
# Một thay đổi nhỏ, rõ ràng, dễ review

# 3. Test kỹ
# Unit test cho exact scenario
# Integration test nếu có thể
# Manual verify trên staging với prod-like data

# 4. Code review bắt buộc — ít nhất 1 người khác review
# Dù khẩn cấp, KHÔNG skip review

# 5. Commit với clear message
git commit -m "hotfix(dev): PROJ-9999 add idempotency check to prevent double charge"
```

### Phase 4: Deploy

```bash
# 1. Deploy lên staging trước — verify fix works
# 2. Data fix script (nếu cần) — test trên staging với prod data
# 3. Deploy lên production với monitoring sẵn sàng
# 4. Immediately sau deploy: monitor error rate, verify fix

# Rollback plan sẵn sàng:
git tag -l "v*" | head -5  # biết version trước đó
# Rollback: deploy lại version cũ nếu fix gây ra vấn đề mới
```

### Phase 5: Data Recovery (nếu cần)

```sql
-- LUÔN chạy trong transaction, LUÔN có rollback plan
BEGIN;

-- 1. Identify affected records
SELECT id, user_id, amount, created_at
FROM payments
WHERE created_at BETWEEN '2024-01-15 14:00:00' AND '2024-01-15 16:30:00'
  AND status = 'COMPLETED'
  AND idempotency_key IS NULL  -- records bị affected
ORDER BY created_at;

-- 2. Verify count trước khi fix
SELECT COUNT(*), SUM(amount) FROM payments WHERE [...];

-- 3. Thực hiện fix (ví dụ: reverse duplicate charges)
INSERT INTO payment_reversals (payment_id, reason, created_by, created_at)
SELECT id, 'HOTFIX_PROJ-9999_DOUBLE_CHARGE', 'system', NOW()
FROM payments WHERE [...duplicate condition...];

-- 4. Verify sau fix
SELECT COUNT(*) FROM payment_reversals WHERE reason = 'HOTFIX_PROJ-9999_DOUBLE_CHARGE';

-- 5. Chỉ COMMIT khi verified đúng
-- ROLLBACK nếu có gì sai
COMMIT;
```

### Phase 6: Communicate

```markdown
## Incident Update — [HH:MM]

**Status**: [Investigating | Mitigated | Resolved]

**Impact**:
- X users affected
- $X,XXX in duplicate charges
- Time range: [start] → [end]

**What happened**: [plain language, 2-3 câu]

**What we did**: [actions taken]

**Next steps**:
- [ ] Refund affected users (ETA: X hours)
- [ ] Post-mortem scheduled: [date]
- [ ] Prevention measures: [list]
```

### Phase 7: Post-Mortem (24-48h sau)

```markdown
## Post-Mortem: [Incident Title]

**Date**: [date]
**Duration**: X hours Y minutes
**Severity**: P1
**On-call**: [name]

### Timeline
[Chronological log of events and actions]

### Root Cause
[Technical root cause]

### Contributing Factors
[Why it wasn't caught earlier / why it happened]

### Impact
[Users, money, reputation]

### Resolution
[What fixed it]

### Action Items
| Action | Owner | Due Date |
|--------|-------|----------|
| Add idempotency to all payment APIs | [name] | [date] |
| Add monitoring alert for duplicate transactions | [name] | [date] |
| Update code review checklist | [name] | [date] |

### Lessons Learned
[What would we do differently]
```

## Hotfix Checklist

```
TRƯỚC KHI DEPLOY:
[ ] Hotfix branch từ đúng production version
[ ] Minimal change — chỉ fix vấn đề
[ ] Unit test cover exact bug scenario
[ ] Ít nhất 1 người review code
[ ] Tested trên staging
[ ] Rollback plan xác định
[ ] Team lead approve

SAU KHI DEPLOY:
[ ] Monitor error rate 30 phút
[ ] Verify fix hoạt động với real traffic
[ ] Merge hotfix vào main branch
[ ] Tag version mới
[ ] Notify team: incident resolved
[ ] Schedule post-mortem
```

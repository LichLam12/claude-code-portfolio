# Skill: Daily Standup Generator

Auto-generate báo cáo standup hàng ngày từ git commits và context công việc.

## Trigger

```
/daily-standup
/daily-standup yesterday
/daily-standup 2024-01-15
```

## Workflow

### 1. Thu thập dữ liệu

```bash
# Commits của tôi hôm qua / hôm nay
git log --author="$(git config user.name)" \
        --since="yesterday 9:00" \
        --until="now" \
        --oneline

# Files đã thay đổi
git diff --stat HEAD~5..HEAD

# Branch hiện tại
git branch --show-current
```

### 2. Parse thông tin từ commits

- Tách JIRA key từ commit message (`PROJ-1234`)
- Identify loại work: feature / fix / review / design
- Group theo ticket nếu nhiều commit cùng ticket

### 3. Infer blockers

Từ context trong commit / branch name:
- Branch còn WIP → đang làm dở
- Commit message có "WIP", "draft", "todo" → chưa xong
- Không có commit từ ticket nào đó nhiều ngày → potential blocker

### 4. Format standup

3 phần chuẩn: Yesterday / Today / Blockers

## Output Template

```markdown
## 📋 Daily Standup — [Ngày hôm nay]

### ✅ Yesterday (Đã làm)
- **[PROJ-1234]** Implement idempotent payment API
  - Added `Idempotency-Key` header validation
  - Integrated double-entry ledger
  - Unit tests: 12 cases, all pass
- **[PROJ-1235]** Code review cho PR #89 của team
  - Found 2 critical issues (float for money, missing auth)
  - Left 5 review comments

### 🔄 Today (Sẽ làm)
- **[PROJ-1234]** Integration test + fix review comments
- **[PROJ-1236]** Start design cho Saga pattern refactor
- Team sync 2pm về API contract với frontend

### 🚧 Blockers
- **[PROJ-1235]** Chờ QA environment setup từ DevOps (raised ticket DEV-456)
- Cần confirm từ PM: spending limit áp dụng daily hay per-transaction?
  → Đã ping trong ticket comment, chờ response

### 📊 Quick Stats
- Commits: 4 | Files changed: 12 | Tests added: 15
- Branch: `feature/PROJ-1234-idempotent-payment`
- MR: [Pending — target EOD]
```

## Tùy chỉnh format

### Format ngắn (Slack / chat nhanh)

```
✅ Done: [PROJ-1234] idempotent payment API + tests
🔄 Today: integration tests, fix review comments
🚧 Blocked: QA env chưa ready (DEV-456)
```

### Format chi tiết (Weekly sync / sprint review)

Thêm:
- Story points completed
- % completion của sprint
- Technical decisions made

## Tips khi trình bày standup

1. **Nói kết quả, không nói hoạt động**
   - ❌ "Tôi đã code payment service"
   - ✅ "Payment API đã implement xong, có idempotency và double-entry ledger, 12 unit tests pass"

2. **Blocker phải kèm action đã làm**
   - ❌ "Bị block bởi QA"
   - ✅ "QA env chưa sẵn sàng — đã raise ticket DEV-456 cho DevOps, ETA chiều nay"

3. **Cụ thể về today**
   - ❌ "Hôm nay tiếp tục làm payment"
   - ✅ "Hôm nay: integration test cho payment API + submit MR trước 5pm"

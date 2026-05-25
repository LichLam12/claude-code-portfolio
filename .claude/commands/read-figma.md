# Skill: Read Figma Design

Đọc Figma link hoặc screenshot → phân tích UI components, extract API requirements, tạo implementation plan cho backend.

## Trigger

```
/read-figma https://figma.com/file/xxx/Payment-Flow
/read-figma [paste screenshot]
/read-figma [mô tả màn hình cần implement]
```

## Workflow

### 1. Identify Screens & User Flow

Map ra flow người dùng qua các màn hình:
```
Screen 1 → [action] → Screen 2 → [action] → Screen 3
```

Ví dụ payment flow:
```
Enter Amount → Confirm Details → PIN/Biometric → Processing → Success/Error
```

### 2. Extract API Requirements

Với mỗi màn hình, xác định:

| Screen | API Call | Method | Endpoint | Notes |
|--------|----------|--------|----------|-------|
| Enter Amount | Validate limit | GET | /accounts/{id}/limits | Hiện realtime limit |
| Confirm | Get recipient info | GET | /recipients/{id} | Avatar, name, bank |
| Submit | Create payment | POST | /payments | Idempotency-Key required |
| Success | Get receipt | GET | /payments/{id}/receipt | |

### 3. Extract Data Model từ UI

Nhìn vào các field hiển thị trên UI → infer data structure:

```json
// Từ màn hình "Transfer Details":
{
  "sender": { "name", "accountNumber", "balance" },
  "recipient": { "name", "bankCode", "accountNumber", "avatarUrl" },
  "transaction": { "amount", "currency", "fee", "total", "note", "scheduledAt" }
}
```

### 4. Identify Business Rules từ UI

- Required fields (có dấu *)
- Validation rules (min/max amount, format)
- Conditional logic (ẩn/hiện element)
- Error states được design sẵn → cần handle ở API
- Loading/empty states → API phải return đúng structure

### 5. Phân tích Performance Requirements

Từ UX expectations:
- Real-time balance display → caching strategy?
- Instant search recipient → debounce + indexed search
- Payment confirmation < 3s → async processing với webhook callback

### 6. Implementation Plan

```markdown
## Backend Implementation Plan

### APIs cần tạo:
1. GET /accounts/{id}/limits — validate spending limit
2. GET /recipients/search?q= — search with pagination
3. POST /payments — create with idempotency
4. GET /payments/{id}/receipt — get receipt

### Data cần thêm:
- `recipients` table (nếu chưa có)
- `transaction_fee_config` table

### Dependency với FE team:
- FE cần: response format cho recipient avatar
- FE cần: error code mapping (INSUFFICIENT_FUNDS, LIMIT_EXCEEDED)
- Sync: API contract review trước ngày X
```

## Output Template

```markdown
## 🎨 Figma Analysis: [Screen/Feature Name]

### User Flow
[Screen A] → [trigger] → [Screen B] → [trigger] → [Screen C]

### APIs Required
| # | Purpose | Endpoint | Priority |
|---|---------|----------|----------|
| 1 | ... | GET /... | P1 |
| 2 | ... | POST /... | P1 |

### Data Model (inferred from UI)
[JSON structure]

### Business Rules Detected
- Field X: required, max 500 chars
- Amount: min 10,000 VND, max 500,000,000 VND
- Error states: [list từ design]

### Questions for Designer/PM
1. State khi recipient account bị inactive?
2. Có cần save recent recipients không?
3. Timeout bao lâu ở Processing screen?

### Implementation Plan
[Ordered task list]
```

## Banking-Specific Checklist

Khi đọc Figma cho banking features:
- [ ] Có màn hình xác nhận trước khi submit không?
- [ ] Error states được design cho các lỗi payment cụ thể?
- [ ] Amount display format (VND vs USD, commas, decimals)?
- [ ] Mask sensitive data (account number: ****1234)?
- [ ] Session timeout behavior được design chưa?
- [ ] Accessibility (color contrast cho người mù màu)?

# Skill: API Contract

Generate OpenAPI 3.0 spec từ requirements hoặc code, và validate contract giữa frontend/backend team.

## Trigger

```
/api-contract PaymentController.java
/api-contract "Create a payment API with idempotency"
/api-contract [Figma screen / Jira ticket]
```

## Workflow

### 1. Input Analysis

Từ bất kỳ input nào (code, requirement, Figma):
- Extract: endpoints, HTTP methods, request/response structure
- Identify: authentication requirements, error codes, pagination

### 2. Generate OpenAPI Spec

```yaml
# Template chuẩn cho banking API
openapi: 3.0.3
info:
  title: Payment Service API
  version: 1.0.0
  description: |
    Payment processing API with idempotency support.
    All monetary amounts are strings in minor units (cents) unless noted.

servers:
  - url: https://api.bank.com/v1
    description: Production
  - url: https://api-staging.bank.com/v1
    description: Staging

security:
  - BearerAuth: []

components:
  securitySchemes:
    BearerAuth:
      type: http
      scheme: bearer
      bearerFormat: JWT

  schemas:
    Money:
      type: object
      required: [amount, currency]
      properties:
        amount:
          type: string
          description: Amount as string to preserve precision
          example: "19.99"
        currency:
          type: string
          pattern: '^[A-Z]{3}$'
          example: "USD"

    Error:
      type: object
      required: [code, message]
      properties:
        code:
          type: string
          example: "INSUFFICIENT_FUNDS"
        message:
          type: string
        details:
          type: object

paths:
  /payments:
    post:
      summary: Create a payment
      operationId: createPayment
      tags: [Payments]
      parameters:
        - name: Idempotency-Key
          in: header
          required: true
          schema:
            type: string
            format: uuid
          description: Unique key for idempotency. Same key = same result.
      requestBody:
        required: true
        content:
          application/json:
            schema:
              $ref: '#/components/schemas/CreatePaymentRequest'
            examples:
              domestic_transfer:
                summary: Domestic bank transfer
                value:
                  fromAccountId: "acc_123"
                  toAccountId: "acc_456"
                  amount: { amount: "1000.00", currency: "USD" }
                  note: "Invoice payment"
      responses:
        '201':
          description: Payment created successfully
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/PaymentResponse'
        '202':
          description: Payment processing (async) — check status via GET /payments/{id}
        '400':
          description: Invalid request
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Error'
              examples:
                invalid_amount:
                  value: { code: "INVALID_AMOUNT", message: "Amount must be positive" }
        '402':
          description: Payment failed
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Error'
              examples:
                insufficient_funds:
                  value: { code: "INSUFFICIENT_FUNDS", message: "Account balance insufficient" }
                limit_exceeded:
                  value: { code: "LIMIT_EXCEEDED", message: "Daily transfer limit exceeded" }
        '409':
          description: Conflict — idempotency key already used with different params
        '422':
          description: Business rule violation
        '429':
          description: Rate limit exceeded
          headers:
            Retry-After:
              schema: { type: integer }
```

### 3. Error Code Registry

Banking API phải có error codes rõ ràng:

```markdown
| Code | HTTP Status | Meaning | Frontend action |
|------|------------|---------|-----------------|
| INSUFFICIENT_FUNDS | 402 | Không đủ tiền | Show balance, suggest top-up |
| LIMIT_EXCEEDED | 402 | Vượt hạn mức | Show limit info, suggest split |
| RECIPIENT_NOT_FOUND | 404 | Không tìm thấy người nhận | Ask user to check |
| ACCOUNT_FROZEN | 403 | Tài khoản bị khóa | Direct to support |
| INVALID_AMOUNT | 400 | Số tiền không hợp lệ | Show validation message |
| DUPLICATE_REQUEST | 409 | Idempotency conflict | Use same key or new key |
| RATE_LIMITED | 429 | Quá nhiều request | Retry after X seconds |
| GATEWAY_TIMEOUT | 504 | Gateway timeout | Check status, don't retry immediately |
```

### 4. Contract Validation Checklist

```
COMPLETENESS
[ ] Tất cả endpoints được document
[ ] Request/response schema đầy đủ field
[ ] Tất cả error codes được list
[ ] Examples cho happy path và error cases

CONSISTENCY
[ ] Naming convention nhất quán (camelCase vs snake_case)
[ ] Date format thống nhất (ISO 8601: 2024-01-15T10:30:00Z)
[ ] Amount format thống nhất (string vs integer cents)
[ ] Pagination format thống nhất

BANKING-SPECIFIC
[ ] Idempotency-Key documented cho mutating endpoints
[ ] Monetary amounts là string (không phải float)
[ ] Currency code đi kèm amount
[ ] Sensitive fields marked (card number → masked in response)
[ ] Rate limits documented
[ ] Webhook payload schema documented
```

### 5. Frontend-Backend Sync

```markdown
## API Contract Review Meeting Agenda

### Trước meeting:
- [ ] Backend share draft OpenAPI spec
- [ ] Frontend review và comment

### Trong meeting:
1. Walk through từng endpoint
2. Confirm: request format FE sẽ gửi
3. Confirm: response format FE cần nhận
4. Agree on: error handling behavior
5. Agree on: loading states và async flows

### Output:
- Signed-off OpenAPI spec
- Error code → UI message mapping
- Mock server URL cho FE development
```

## Output khi dùng skill

```markdown
## 📋 API Contract: Payment Service

### Endpoints Generated (5)
| Method | Path | Purpose |
|--------|------|---------|
| POST | /payments | Create payment (with idempotency) |
| GET | /payments/{id} | Get payment status |
| GET | /payments/{id}/receipt | Download receipt |
| POST | /payments/{id}/cancel | Cancel pending payment |
| GET | /accounts/{id}/limits | Get transfer limits |

### Key Design Decisions
- Amount: **string format** ("19.99" not 19.99) — precision
- Async pattern: POST returns 202, poll GET for status
- Idempotency: required header on POST, PUT, PATCH

### Error Codes (8 defined)
[list...]

### Files Generated
- `api-spec/payment-service-v1.yaml` — OpenAPI spec
- `api-spec/postman-collection.json` — Postman collection
- `api-spec/error-codes.md` — Error code registry

### Next Step
Share `payment-service-v1.yaml` với frontend team → mock server setup → parallel development
```

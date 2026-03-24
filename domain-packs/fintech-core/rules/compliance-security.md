# Compliance & Security Standards - Financial Systems

> Vi phạm compliance = phạt hàng triệu đô + mất license.
> Security không phải feature, mà là requirement.

---

## 1. Data Classification

| Level | Ví dụ | Xử lý |
|-------|-------|-------|
| **PCI (Card Data)** | Card number, CVV, expiry | Tokenize, KHÔNG lưu raw, encrypt at rest |
| **PII (Personal)** | SSN, DOB, address, phone | Encrypt at rest, mask in logs, access control |
| **Sensitive Financial** | Account balance, transactions | Encrypt at rest, audit access |
| **Internal** | Order ID, status | Standard security |
| **Public** | Product name, pricing | No special handling |

---

## 2. PCI-DSS Rules (Credit Card)

```java
// ❌ CHẾT NGƯỜI - Vi phạm PCI-DSS
log.info("Processing card: {}", cardNumber);           // NEVER LOG!
String card = request.getCardNumber();                  // NEVER store raw!
db.save(new Payment(cardNumber, cvv, expiry));         // INSTANT VIOLATION!

// ✅ ĐÚNG - Tokenize via payment gateway
public class PaymentService {

    private final StripeClient stripe;

    public PaymentResult charge(PaymentRequest request) {
        // 1. Card data goes DIRECTLY to Stripe - never touches our server
        // 2. We only store the token
        PaymentIntent intent = stripe.paymentIntents().create(
            PaymentIntentCreateParams.builder()
                .setAmount(request.getAmountInCents())
                .setCurrency("usd")
                .setPaymentMethod(request.getPaymentMethodId())  // Token, not card
                .build()
        );

        // 3. Store only reference, never card data
        return PaymentResult.builder()
            .transactionId(intent.getId())
            .status(intent.getStatus())
            .last4(intent.getPaymentMethod().getCard().getLast4())  // Only last 4
            .build();
    }
}
```

**Rules:**
- Card data (PAN, CVV, expiry) KHÔNG BAO GIỜ đi qua server của ta
- Dùng tokenization (Stripe, Adyen, Braintree)
- Chỉ lưu: token, last4, card brand
- Log KHÔNG ĐƯỢC chứa card number, kể cả masked

---

## 3. PII Handling

```java
// Encryption at rest
@Entity
public class Customer {
    @Id
    private Long id;

    private String name;                    // Plaintext OK

    @Convert(converter = EncryptedStringConverter.class)
    private String ssn;                     // Encrypted in DB

    @Convert(converter = EncryptedStringConverter.class)
    private String dateOfBirth;             // Encrypted in DB

    @Convert(converter = EncryptedStringConverter.class)
    private String bankAccountNumber;       // Encrypted in DB
}

// Converter
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final EncryptionService encryption;

    @Override
    public String convertToDatabaseColumn(String value) {
        return value == null ? null : encryption.encrypt(value);
    }

    @Override
    public String convertToEntityAttribute(String dbValue) {
        return dbValue == null ? null : encryption.decrypt(dbValue);
    }
}
```

### Masking in Logs & API

```java
public class DataMasker {

    public static String maskSSN(String ssn) {
        // "123-45-6789" → "***-**-6789"
        if (ssn == null || ssn.length() < 4) return "****";
        return "***-**-" + ssn.substring(ssn.length() - 4);
    }

    public static String maskAccount(String account) {
        // "1234567890" → "******7890"
        if (account == null || account.length() < 4) return "****";
        return "*".repeat(account.length() - 4) + account.substring(account.length() - 4);
    }

    public static String maskEmail(String email) {
        // "john.doe@email.com" → "j***e@email.com"
        int at = email.indexOf('@');
        if (at <= 1) return "***@" + email.substring(at + 1);
        return email.charAt(0) + "***" + email.charAt(at - 1) + email.substring(at);
    }
}
```

```java
// Trong logging
log.info("Processing customer: id={}, ssn={}, account={}",
    customer.getId(),
    DataMasker.maskSSN(customer.getSsn()),        // ***-**-6789
    DataMasker.maskAccount(customer.getAccount())  // ******7890
);
```

---

## 4. Authentication & Authorization

```java
// Financial endpoints LUÔN CẦN:
// 1. Authentication (ai đang gọi?)
// 2. Authorization (có quyền không?)
// 3. Rate limiting (chống abuse)
// 4. Audit logging (ai làm gì, khi nào?)

@RestController
@RequestMapping("/api/v2/transfers")
public class TransferController {

    @PostMapping
    @PreAuthorize("hasRole('TRANSFER_CREATE')")     // Authorization
    @RateLimit(value = 10, period = Duration.ofMinutes(1))  // Rate limit
    @Audited(action = "CREATE_TRANSFER")             // Audit
    public ResponseEntity<TransferResponse> createTransfer(
            @AuthenticationPrincipal UserDetails user,   // Authentication
            @Valid @RequestBody TransferRequest request) {
        // ...
    }
}
```

### Transaction Signing (High-value operations)

```java
// Transactions > threshold cần 2FA hoặc signing
@Service
public class TransferService {

    private static final BigDecimal HIGH_VALUE_THRESHOLD = new BigDecimal("10000");

    public TransferResult execute(TransferRequest request, UserDetails user) {
        if (request.getAmount().compareTo(HIGH_VALUE_THRESHOLD) > 0) {
            // Require additional verification
            if (!twoFactorService.verify(user.getId(), request.getOtpCode())) {
                throw new AdditionalVerificationRequired("2FA required for high-value transfer");
            }
        }
        // ... process transfer
    }
}
```

---

## 5. SOX Compliance (Sarbanes-Oxley)

**Áp dụng cho**: Public companies, financial reporting

```java
// SOX yêu cầu:
// 1. Segregation of duties - Người tạo ≠ người approve
// 2. Change management - Mọi thay đổi phải có approval
// 3. Access controls - Least privilege
// 4. Audit trails - Immutable logs

@Service
public class ApprovalService {

    /**
     * SOX: Transaction creator cannot be the approver.
     */
    public void approve(Long transactionId, Long approverId) {
        Transaction txn = transactionRepo.findById(transactionId)
            .orElseThrow(() -> new NotFoundException("Transaction", transactionId));

        // Segregation of duties check
        if (txn.getCreatedBy().equals(approverId)) {
            throw new SOXViolationException(
                "Creator cannot approve their own transaction (SOX segregation of duties)"
            );
        }

        txn.setStatus(TransactionStatus.APPROVED);
        txn.setApprovedBy(approverId);
        txn.setApprovedAt(LocalDateTime.now());
        transactionRepo.save(txn);
    }
}
```

---

## 6. AML (Anti-Money Laundering)

```java
// Transaction monitoring rules
@Service
public class AMLScreeningService {

    // Rule: Flag transactions > threshold
    private static final BigDecimal CTR_THRESHOLD = new BigDecimal("10000"); // US: $10,000

    // Rule: Flag structured transactions (splitting to avoid threshold)
    private static final BigDecimal STRUCTURING_WINDOW = Duration.ofDays(1);
    private static final BigDecimal STRUCTURING_TOTAL = new BigDecimal("10000");

    public AMLResult screen(Transaction transaction) {
        List<AMLFlag> flags = new ArrayList<>();

        // 1. Currency Transaction Report threshold
        if (transaction.getAmount().compareTo(CTR_THRESHOLD) >= 0) {
            flags.add(AMLFlag.CTR_THRESHOLD_EXCEEDED);
        }

        // 2. Structuring detection
        BigDecimal recentTotal = transactionRepo
            .sumByCustomerInPeriod(transaction.getCustomerId(), STRUCTURING_WINDOW);
        if (recentTotal.add(transaction.getAmount()).compareTo(STRUCTURING_TOTAL) >= 0) {
            flags.add(AMLFlag.POSSIBLE_STRUCTURING);
        }

        // 3. Sanctions list check
        if (sanctionsService.isOnList(transaction.getCounterparty())) {
            flags.add(AMLFlag.SANCTIONS_HIT);
        }

        return new AMLResult(flags);
    }
}
```

---

## Checklist - Mỗi khi code financial system

- [ ] Không log/store PII/card data raw
- [ ] PII encrypted at rest
- [ ] Sensitive data masked in logs
- [ ] Authentication + Authorization trên mọi endpoint
- [ ] Rate limiting trên mutation endpoints
- [ ] Audit trail cho mọi data change
- [ ] High-value transactions có additional verification
- [ ] AML screening cho transactions
- [ ] Segregation of duties (creator ≠ approver)
- [ ] Encryption in transit (TLS) + at rest (AES-256)

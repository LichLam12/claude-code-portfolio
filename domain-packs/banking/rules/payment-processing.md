# Payment Processing Patterns - Banking

> Payment flows involve money movement. Every edge case = potential financial loss.

---

## 1. Payment Methods & Flows

### ACH (Automated Clearing House)

```
Initiation → Submission → Processing → Settlement
   Day 0        Day 0      Day 1-2      Day 2-3

Timeline: 2-3 business days
Reversible: Yes (up to 60 days for consumer)
Cost: $0.20-0.50 per transaction
Use case: Payroll, bill payments, recurring
```

```java
@Service
public class ACHPaymentService {

    /**
     * ACH is asynchronous - payment is NOT instant.
     * Status updates come via webhooks.
     */
    public PaymentResult initiateACH(ACHRequest request) {
        // 1. Validate bank account (micro-deposit verification)
        if (!bankAccountService.isVerified(request.getBankAccountId())) {
            throw new UnverifiedBankAccountException(request.getBankAccountId());
        }

        // 2. Check for NSF (Non-Sufficient Funds) history
        if (riskService.hasRecentNSF(request.getCustomerId())) {
            throw new HighRiskTransactionException("Recent NSF on account");
        }

        // 3. Create pending transaction
        Transaction txn = Transaction.builder()
            .type(PaymentType.ACH)
            .status(TransactionStatus.INITIATED)
            .amount(request.getAmount())
            .settlementDate(calculateSettlementDate()) // T+2
            .build();

        // 4. Submit to ACH network
        ACHSubmission submission = achGateway.submit(txn);

        txn.setExternalId(submission.getTraceNumber());
        txn.setStatus(TransactionStatus.PENDING);
        transactionRepo.save(txn);

        return PaymentResult.pending(txn.getId(), txn.getSettlementDate());
    }

    /**
     * ACH Return handling (bounced payment).
     * Common return codes:
     * R01 - Insufficient Funds
     * R02 - Account Closed
     * R03 - No Account Found
     * R10 - Customer Advises Not Authorized
     */
    @EventListener
    public void handleACHReturn(ACHReturnEvent event) {
        Transaction txn = transactionRepo.findByExternalId(event.getTraceNumber())
            .orElseThrow();

        txn.setStatus(TransactionStatus.FAILED);
        txn.setStatusReason("ACH Return: " + event.getReturnCode());
        transactionRepo.save(txn);

        // Reverse any credits that were provisionally applied
        ledgerService.reverseProvisionalCredit(txn.getId());

        // Notify customer
        notificationService.paymentFailed(txn.getCustomerId(), event.getReturnCode());
    }
}
```

### Wire Transfer

```
Initiation → Verification → Submission → Settlement
   Day 0        Day 0         Day 0      Day 0 (same day)

Timeline: Same day (domestic), 1-3 days (international)
Reversible: Generally NO (very difficult to reverse)
Cost: $15-50 per transaction
Use case: Large transfers, international, time-sensitive
```

### Card Payments (Visa/Mastercard)

```
Authorization → Capture → Settlement → Funding
  Seconds       0-7 days   1-2 days    1-2 days

Two-step flow:
1. Authorize: "Is there $100 available?" → Hold funds
2. Capture: "Actually charge the $100" → Initiate transfer
```

```java
@Service
public class CardPaymentService {

    /**
     * Two-step card payment.
     * Step 1: Authorize (hold funds)
     * Step 2: Capture (charge) - can be partial
     */
    public AuthorizationResult authorize(CardPaymentRequest request) {
        // Auth only - no charge yet
        PaymentIntent intent = stripe.paymentIntents().create(
            PaymentIntentCreateParams.builder()
                .setAmount(request.getAmountInCents())
                .setCurrency("usd")
                .setCaptureMethod(CaptureMethod.MANUAL)  // Auth only
                .build()
        );

        // Store authorization
        Authorization auth = Authorization.builder()
            .externalId(intent.getId())
            .amount(request.getAmount())
            .status(AuthStatus.AUTHORIZED)
            .expiresAt(LocalDateTime.now().plusDays(7))  // Auth expires
            .build();
        authRepo.save(auth);

        return AuthorizationResult.success(auth.getId());
    }

    /**
     * Capture authorized amount. Can be less than authorized.
     */
    public CaptureResult capture(Long authId, BigDecimal captureAmount) {
        Authorization auth = authRepo.findById(authId).orElseThrow();

        if (auth.getStatus() != AuthStatus.AUTHORIZED) {
            throw new InvalidStateException("Auth not in AUTHORIZED state");
        }
        if (auth.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new AuthorizationExpiredException(authId);
        }
        if (captureAmount.compareTo(auth.getAmount()) > 0) {
            throw new CaptureExceedsAuthException(captureAmount, auth.getAmount());
        }

        stripe.paymentIntents().capture(auth.getExternalId(),
            PaymentIntentCaptureParams.builder()
                .setAmountToCapture(toCents(captureAmount))
                .build()
        );

        auth.setStatus(AuthStatus.CAPTURED);
        auth.setCapturedAmount(captureAmount);
        authRepo.save(auth);

        return CaptureResult.success(auth.getId());
    }
}
```

---

## 2. Webhook Handling (Payment Status Updates)

```java
@RestController
@RequestMapping("/webhooks")
@Slf4j
public class PaymentWebhookController {

    /**
     * Stripe webhook endpoint.
     * CRITICAL: Must be idempotent - Stripe retries on failure.
     */
    @PostMapping("/stripe")
    public ResponseEntity<Void> handleStripeWebhook(
            @RequestBody String payload,
            @RequestHeader("Stripe-Signature") String signature) {

        // 1. Verify signature (prevent spoofing)
        Event event;
        try {
            event = Webhook.constructEvent(payload, signature, webhookSecret);
        } catch (SignatureVerificationException e) {
            log.warn("Invalid webhook signature");
            return ResponseEntity.badRequest().build();
        }

        // 2. Idempotent processing
        String eventId = event.getId();
        if (webhookLogRepo.existsByEventId(eventId)) {
            log.info("Duplicate webhook ignored: eventId={}", eventId);
            return ResponseEntity.ok().build();  // Already processed
        }

        // 3. Process based on event type
        try {
            switch (event.getType()) {
                case "payment_intent.succeeded" -> handlePaymentSuccess(event);
                case "payment_intent.payment_failed" -> handlePaymentFailure(event);
                case "charge.refunded" -> handleRefund(event);
                case "charge.dispute.created" -> handleDispute(event);
            }

            // 4. Log successful processing
            webhookLogRepo.save(new WebhookLog(eventId, event.getType(), "PROCESSED"));

        } catch (Exception e) {
            log.error("Webhook processing failed: eventId={}, type={}",
                eventId, event.getType(), e);
            webhookLogRepo.save(new WebhookLog(eventId, event.getType(), "FAILED"));
            return ResponseEntity.status(500).build();  // Stripe will retry
        }

        return ResponseEntity.ok().build();
    }
}
```

---

## 3. Retry & Dead Letter Queue

```java
@Service
public class PaymentRetryService {

    /**
     * Exponential backoff retry for failed payments.
     * Max 3 retries: 1 hour, 4 hours, 24 hours.
     */
    private static final int[] RETRY_DELAYS_HOURS = {1, 4, 24};

    @Scheduled(fixedDelay = 300_000)  // Check every 5 min
    public void processRetryQueue() {
        List<Transaction> retriable = transactionRepo
            .findRetriableTransactions(LocalDateTime.now());

        for (Transaction txn : retriable) {
            if (txn.getRetryCount() >= RETRY_DELAYS_HOURS.length) {
                // Max retries exceeded → Dead Letter Queue
                txn.setStatus(TransactionStatus.DEAD_LETTER);
                transactionRepo.save(txn);
                alertService.critical("Payment exceeded max retries", txn);
                continue;
            }

            try {
                paymentProcessor.retry(txn);
                txn.setStatus(TransactionStatus.COMPLETED);
            } catch (Exception e) {
                txn.setRetryCount(txn.getRetryCount() + 1);
                int delayHours = RETRY_DELAYS_HOURS[txn.getRetryCount() - 1];
                txn.setNextRetryAt(LocalDateTime.now().plusHours(delayHours));
                txn.setLastError(e.getMessage());
                log.warn("Payment retry failed: txnId={}, attempt={}, nextRetry={}h",
                    txn.getId(), txn.getRetryCount(), delayHours);
            }
            transactionRepo.save(txn);
        }
    }
}
```

---

## Checklist

- [ ] Idempotency trên tất cả payment endpoints
- [ ] Webhook signature verification
- [ ] Webhook idempotent processing (deduplicate by eventId)
- [ ] ACH return codes handled
- [ ] Card auth expiration checked
- [ ] Retry with exponential backoff
- [ ] Dead letter queue cho failed retries
- [ ] Reconciliation daily

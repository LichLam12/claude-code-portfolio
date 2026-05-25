package com.bank.payment;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Idempotent payment service — safe to call multiple times with same idempotency key.
 * Pattern: store result on first call, return cached result on retry.
 *
 * Generated with Claude Code using /implement command + fintech-core domain rules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotentPaymentService {

    private final PaymentRepository paymentRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final DoubleEntryLedger ledger;
    private final PaymentGatewayClient gatewayClient;
    private final AuditLogger auditLogger;

    @Transactional
    public PaymentResult processPayment(PaymentRequest request, String idempotencyKey) {
        // Step 1: Check if this request was already processed
        Optional<IdempotencyRecord> existing = idempotencyKeyRepository.findByKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Duplicate payment request detected. key={} returning cached result", idempotencyKey);
            return existing.get().getCachedResult();
        }

        // Step 2: Lock the idempotency key to prevent concurrent duplicate processing
        idempotencyKeyRepository.lockKey(idempotencyKey);

        try {
            PaymentResult result = executePayment(request, idempotencyKey);

            // Step 3: Cache the result so retries return same response
            idempotencyKeyRepository.save(IdempotencyRecord.builder()
                .key(idempotencyKey)
                .result(result)
                .expiresAt(Instant.now().plusSeconds(86400 * 3)) // 72h TTL
                .build());

            return result;

        } catch (Exception e) {
            // Do NOT cache failures — allow client to retry
            idempotencyKeyRepository.releaseKey(idempotencyKey);
            throw e;
        }
    }

    private PaymentResult executePayment(PaymentRequest request, String idempotencyKey) {
        // Validate request
        request.validate();

        // Create payment record in PENDING state
        Payment payment = Payment.builder()
            .id(UUID.randomUUID())
            .idempotencyKey(idempotencyKey)
            .amount(request.getAmount())       // Money object (BigDecimal + Currency)
            .sourceAccountId(request.getFrom())
            .destinationAccountId(request.getTo())
            .status(PaymentStatus.PENDING)
            .createdAt(Instant.now())
            .build();

        paymentRepository.save(payment);
        auditLogger.log(AuditEvent.PAYMENT_INITIATED, payment);

        try {
            // Call external gateway (with idempotency key passed through)
            GatewayResponse gatewayResponse = gatewayClient.charge(
                GatewayRequest.from(payment, idempotencyKey)
            );

            if (gatewayResponse.isSuccess()) {
                // Record double-entry ledger entries
                ledger.recordTransfer(
                    payment.getSourceAccountId(),
                    payment.getDestinationAccountId(),
                    payment.getAmount(),
                    payment.getId()
                );

                payment.complete(gatewayResponse.getExternalRef());
                paymentRepository.save(payment);
                auditLogger.log(AuditEvent.PAYMENT_COMPLETED, payment);

                return PaymentResult.success(payment.getId(), gatewayResponse.getExternalRef());

            } else {
                payment.fail(gatewayResponse.getErrorCode(), gatewayResponse.getErrorMessage());
                paymentRepository.save(payment);
                auditLogger.log(AuditEvent.PAYMENT_FAILED, payment);

                return PaymentResult.failure(payment.getId(), gatewayResponse.getErrorCode());
            }

        } catch (GatewayTimeoutException e) {
            // Timeout: status unknown — mark as PROCESSING, webhook will resolve
            payment.setStatus(PaymentStatus.PROCESSING);
            paymentRepository.save(payment);
            auditLogger.log(AuditEvent.PAYMENT_TIMEOUT, payment);

            return PaymentResult.processing(payment.getId());
        }
    }
}

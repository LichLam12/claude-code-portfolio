package com.bank.saga;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.UUID;

/**
 * Orchestration Saga for distributed payment flow.
 *
 * Flow:  RESERVE funds → CHARGE gateway → SETTLE ledger → NOTIFY
 * Compensations (on failure):
 *   CHARGE fails  → RELEASE reservation
 *   SETTLE fails  → REFUND gateway → RELEASE reservation
 *
 * Each step is idempotent. Compensations are also idempotent.
 * Generated with Claude Code using /design command + fintech-core/rules/transaction-safety.md
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentSagaOrchestrator {

    private final FundsReservationService reservationService;
    private final PaymentGatewayClient gatewayClient;
    private final DoubleEntryLedger ledger;
    private final NotificationService notificationService;
    private final SagaStateRepository sagaStateRepository;

    @Transactional
    public SagaResult execute(PaymentSagaRequest request) {
        UUID sagaId = UUID.randomUUID();
        SagaState state = SagaState.create(sagaId, request);
        sagaStateRepository.save(state);

        log.info("Starting payment saga. sagaId={} amount={}", sagaId, request.getAmount());

        // Step 1: Reserve funds (prevent overdraft during processing)
        try {
            reservationService.reserve(
                request.getSourceAccountId(),
                request.getAmount(),
                sagaId
            );
            state.advance(SagaStep.FUNDS_RESERVED);
            sagaStateRepository.save(state);
        } catch (InsufficientFundsException e) {
            state.fail(SagaStep.RESERVE_FUNDS, e.getMessage());
            sagaStateRepository.save(state);
            return SagaResult.failed(sagaId, "INSUFFICIENT_FUNDS");
        }

        // Step 2: Charge via payment gateway
        GatewayResponse gatewayResponse;
        try {
            gatewayResponse = gatewayClient.charge(
                GatewayRequest.from(request, sagaId.toString()) // sagaId as idempotency key
            );
            state.advance(SagaStep.GATEWAY_CHARGED);
            state.setExternalRef(gatewayResponse.getExternalRef());
            sagaStateRepository.save(state);
        } catch (Exception e) {
            log.error("Gateway charge failed. sagaId={} Compensating: releasing reservation.", sagaId, e);
            compensateReleaseReservation(sagaId, request);
            state.fail(SagaStep.CHARGE_GATEWAY, e.getMessage());
            sagaStateRepository.save(state);
            return SagaResult.failed(sagaId, "GATEWAY_ERROR");
        }

        // Step 3: Settle in double-entry ledger
        try {
            ledger.recordTransfer(
                request.getSourceAccountId(),
                request.getDestinationAccountId(),
                request.getAmount(),
                sagaId
            );
            reservationService.release(request.getSourceAccountId(), sagaId); // release hold
            state.advance(SagaStep.LEDGER_SETTLED);
            sagaStateRepository.save(state);
        } catch (Exception e) {
            log.error("Ledger settlement failed. sagaId={} Compensating: refund + release.", sagaId, e);
            compensateRefundGateway(sagaId, gatewayResponse.getExternalRef(), request);
            compensateReleaseReservation(sagaId, request);
            state.fail(SagaStep.SETTLE_LEDGER, e.getMessage());
            sagaStateRepository.save(state);
            return SagaResult.failed(sagaId, "SETTLEMENT_ERROR");
        }

        // Step 4: Notify (non-critical — failure here does NOT roll back)
        try {
            notificationService.sendPaymentSuccess(request.getUserId(), request.getAmount());
        } catch (Exception e) {
            log.warn("Notification failed but payment succeeded. sagaId={}", sagaId, e);
        }

        state.complete();
        sagaStateRepository.save(state);
        log.info("Payment saga completed. sagaId={}", sagaId);

        return SagaResult.success(sagaId, gatewayResponse.getExternalRef());
    }

    private void compensateReleaseReservation(UUID sagaId, PaymentSagaRequest request) {
        try {
            reservationService.release(request.getSourceAccountId(), sagaId);
        } catch (Exception e) {
            // Log for manual reconciliation — compensation MUST be idempotent
            log.error("CRITICAL: Compensation failed to release reservation. sagaId={} MANUAL_INTERVENTION_REQUIRED", sagaId, e);
        }
    }

    private void compensateRefundGateway(UUID sagaId, String externalRef, PaymentSagaRequest request) {
        try {
            gatewayClient.refund(externalRef, request.getAmount(), sagaId.toString());
        } catch (Exception e) {
            log.error("CRITICAL: Compensation failed to refund gateway. sagaId={} externalRef={} MANUAL_INTERVENTION_REQUIRED", sagaId, externalRef, e);
        }
    }
}

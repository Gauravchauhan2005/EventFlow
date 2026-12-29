package com.eventflow.payment.service;

import com.eventflow.payment.config.PaymentProperties;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * Simulated external payment gateway supporting:
 *  - Deterministic test triggers (customerId containing "decline"/"fail" -> permanent failure;
 *    "timeout" -> retryable timeout; "flaky" -> fails first attempt then succeeds)
 *  - Runtime-configurable failureRate & timeoutRate for operational demos
 */
@Component
public class SimulatedPaymentGateway {

    public enum GatewayOutcome {
        SUCCEEDED,
        TIMEOUT,
        RETRYABLE_ERROR,
        PERMANENT_ERROR
    }

    public record GatewayResult(
            GatewayOutcome outcome,
            String responseCode,
            String message,
            String gatewayReference,
            int latencyMs
    ) {}

    public record SimulationConfig(double failureRate, double timeoutRate, boolean forcePoisonPill) {}

    private final AtomicReference<SimulationConfig> config;

    public SimulatedPaymentGateway(PaymentProperties props) {
        this.config = new AtomicReference<>(new SimulationConfig(
                props.simulation().failureRate(),
                props.simulation().timeoutRate(),
                false
        ));
    }

    public SimulationConfig getConfig() {
        return config.get();
    }

    public SimulationConfig updateConfig(SimulationConfig next) {
        double fail = Math.max(0.0, Math.min(1.0, next.failureRate()));
        double timeout = Math.max(0.0, Math.min(1.0, next.timeoutRate()));
        SimulationConfig sanitized = new SimulationConfig(fail, timeout, next.forcePoisonPill());
        config.set(sanitized);
        return sanitized;
    }

    public GatewayResult charge(String transactionRef, String customerId, long amountCents, String currency, int attempt) {
        long startNs = System.nanoTime();
        String lowerCustomer = customerId != null ? customerId.toLowerCase() : "";

        // Deterministic testing hooks
        if (lowerCustomer.contains("decline") || lowerCustomer.contains("fail")) {
            return new GatewayResult(
                    GatewayOutcome.PERMANENT_ERROR,
                    "CARD_DECLINED",
                    "Card issuer permanently declined transaction " + transactionRef,
                    null,
                    elapsedMs(startNs)
            );
        }
        if (lowerCustomer.contains("timeout")) {
            return new GatewayResult(
                    GatewayOutcome.TIMEOUT,
                    "GATEWAY_TIMEOUT",
                    "Simulated upstream timeout on attempt " + attempt,
                    null,
                    elapsedMs(startNs) + 25
            );
        }
        if (lowerCustomer.contains("flaky") && attempt == 1) {
            return new GatewayResult(
                    GatewayOutcome.RETRYABLE_ERROR,
                    "TEMP_UNAVAILABLE",
                    "Simulated transient 503 on attempt 1",
                    null,
                    elapsedMs(startNs) + 10
            );
        }

        // Probabilistic simulation rates (configurable from Ops Dashboard)
        SimulationConfig sim = config.get();
        double roll = ThreadLocalRandom.current().nextDouble();
        if (roll < sim.timeoutRate()) {
            return new GatewayResult(
                    GatewayOutcome.TIMEOUT,
                    "GATEWAY_TIMEOUT",
                    "Probabilistic simulated timeout",
                    null,
                    elapsedMs(startNs) + 30
            );
        }
        if (roll < sim.timeoutRate() + sim.failureRate()) {
            return new GatewayResult(
                    GatewayOutcome.PERMANENT_ERROR,
                    "INSUFFICIENT_FUNDS",
                    "Probabilistic simulated permanent decline",
                    null,
                    elapsedMs(startNs)
            );
        }

        String ref = "GW-" + UUID.randomUUID().toString().substring(0, 10).toUpperCase();
        return new GatewayResult(
                GatewayOutcome.SUCCEEDED,
                "APPROVED",
                "Payment approved for " + amountCents + " " + currency,
                ref,
                elapsedMs(startNs) + 8
        );
    }

    private static int elapsedMs(long startNs) {
        return (int) Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
    }
}

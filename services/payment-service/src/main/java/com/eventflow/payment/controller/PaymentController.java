package com.eventflow.payment.controller;

import com.eventflow.payment.entity.PaymentAttemptEntity;
import com.eventflow.payment.entity.PaymentEntity;
import com.eventflow.payment.repository.OutboxEventRepository;
import com.eventflow.payment.repository.PaymentAttemptRepository;
import com.eventflow.payment.repository.PaymentRepository;
import com.eventflow.payment.service.SimulatedPaymentGateway;
import com.eventflow.payment.service.SimulatedPaymentGateway.SimulationConfig;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final OutboxEventRepository outboxRepository;
    private final SimulatedPaymentGateway gateway;

    public PaymentController(
            PaymentRepository paymentRepository,
            PaymentAttemptRepository attemptRepository,
            OutboxEventRepository outboxRepository,
            SimulatedPaymentGateway gateway
    ) {
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.outboxRepository = outboxRepository;
        this.gateway = gateway;
    }

    @GetMapping
    public List<PaymentEntity> listRecent() {
        return paymentRepository.findTop50ByOrderByCreatedAtDesc();
    }

    @GetMapping("/order/{orderId}")
    public ResponseEntity<Map<String, Object>> getByOrderId(@PathVariable String orderId) {
        return paymentRepository.findByOrderId(orderId)
                .map(payment -> {
                    List<PaymentAttemptEntity> attempts = attemptRepository
                            .findByPaymentIdOrderByAttemptNumberAsc(payment.getId());
                    return ResponseEntity.ok(Map.<String, Object>of(
                            "payment", payment,
                            "attempts", attempts
                    ));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/stats")
    public Map<String, Long> stats() {
        long succeeded = paymentRepository.countByStatus("SUCCEEDED");
        long failed = paymentRepository.countByStatus("FAILED_PERMANENT");
        long pending = paymentRepository.countByStatus("PENDING") + paymentRepository.countByStatus("PROCESSING");
        return Map.of(
                "totalPayments", succeeded + failed + pending,
                "succeededPayments", succeeded,
                "failedPayments", failed,
                "pendingPayments", pending
        );
    }

    @GetMapping("/outbox/stats")
    public Map<String, Long> outboxStats() {
        return Map.of(
                "pending", outboxRepository.countByStatus("PENDING"),
                "published", outboxRepository.countByStatus("PUBLISHED"),
                "failed", outboxRepository.countByStatus("FAILED")
        );
    }

    @GetMapping("/simulation")
    public SimulationConfig getSimulation() {
        return gateway.getConfig();
    }

    @PostMapping("/simulation")
    public SimulationConfig updateSimulation(@RequestBody SimulationConfig next) {
        return gateway.updateConfig(next);
    }
}

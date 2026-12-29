package com.eventflow.payment.repository;

import com.eventflow.payment.entity.PaymentEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<PaymentEntity, UUID> {
    Optional<PaymentEntity> findByOrderId(String orderId);
    List<PaymentEntity> findTop50ByOrderByCreatedAtDesc();
    long countByStatus(String status);
}

package com.rushcrew.payment_service.domain.repository;

import com.rushcrew.payment_service.domain.model.Payment;

import com.rushcrew.payment_service.domain.vo.PaymentStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository {

    Payment save(Payment payment);
    Optional<Payment> findById(UUID paymentId);
    Optional<Payment> findByOrderId(UUID orderId);
    Optional<Payment> findByPortonePaymentId(String portonePaymentId);
    Optional<Payment> findByIdForUpdate(UUID paymentId);
    Optional<UUID> findOrderIdByPortonePaymentId(String portonePaymentId);
    List<Payment> findAllByOrderIdForUpdate(UUID orderId);
    List<Payment> findCompletedEventNotSent(PaymentStatus status, int limit);
    void markCompletedEventSent(UUID paymentId);
}

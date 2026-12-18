package com.rushcrew.payment_service.infrastructure.repository;

import com.rushcrew.payment_service.domain.model.Payment;
import com.rushcrew.payment_service.domain.repository.PaymentRepository;
import com.rushcrew.payment_service.domain.vo.PaymentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PaymentRepositoryImpl implements PaymentRepository {

    private final PaymentJpaRepository repository;

    @Override
    public Payment save(Payment payment) {
        return repository.save(payment);
    }

    @Override
    public Optional<Payment> findById(UUID paymentId) {
        return repository.findById(paymentId);
    }

    @Override
    public Optional<Payment> findByOrderId(UUID orderId) {
        List<Payment> payments = repository.findAllByOrderIdOrderByCreatedAtDesc(orderId);
        return payments.stream()
                .filter(p -> p.getStatus().isPaid())
                .findFirst()
                .or(() -> payments.stream().findFirst());
    }

    @Override
    public Optional<Payment> findByPortonePaymentId(String portonePaymentId) {
        return repository.findByPortonePaymentId(portonePaymentId);
    }

    @Override
    public Optional<Payment> findByIdForUpdate(UUID paymentId) {
        return repository.findByIdForUpdate(paymentId);
    }

    @Override
    public Optional<UUID> findOrderIdByPortonePaymentId(String portonePaymentId) {
        return repository.findOrderIdByPortonePaymentId(portonePaymentId);
    }

    @Override
    public List<Payment> findAllByOrderIdForUpdate(UUID orderId) {
        return repository.findAllByOrderIdForUpdate(orderId);
    }

    @Override
    public List<Payment> findCompletedEventNotSent(PaymentStatus status, int limit) {
        return repository.findByStatusAndCompletedEventSentAtIsNullOrderByCreatedAtAsc(
                status, PageRequest.of(0, limit));
    }

    @Override
    public void markCompletedEventSent(UUID paymentId) {
        repository.markCompletedEventSent(paymentId, Instant.now());
    }
}

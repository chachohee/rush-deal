package com.rushcrew.payment_service.infrastructure.repository;

import com.rushcrew.payment_service.domain.model.Payment;
import com.rushcrew.payment_service.domain.vo.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentJpaRepository extends JpaRepository<Payment, UUID> {

    List<Payment> findAllByOrderIdOrderByCreatedAtDesc(UUID orderId);

    Optional<Payment> findByPortonePaymentId(String portonePaymentId);

    @Query("SELECT p.orderId FROM Payment p WHERE p.portonePaymentId = :portonePaymentId")
    Optional<UUID> findOrderIdByPortonePaymentId(@Param("portonePaymentId") String portonePaymentId);

    /** 같은 주문의 결제를 한 번에 한 요청만 처리하도록 잠근다. 순서를 고정해 교착 상태를 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.orderId = :orderId ORDER BY p.paymentId")
    List<Payment> findAllByOrderIdForUpdate(@Param("orderId") UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.paymentId = :paymentId")
    Optional<Payment> findByIdForUpdate(@Param("paymentId") UUID paymentId);

    List<Payment> findByStatusAndCompletedEventSentAtIsNullOrderByCreatedAtAsc(
            PaymentStatus status, Pageable pageable);

    @Modifying
    @Query("UPDATE Payment p SET p.completedEventSentAt = :sentAt WHERE p.paymentId = :paymentId")
    void markCompletedEventSent(@Param("paymentId") UUID paymentId, @Param("sentAt") Instant sentAt);
}

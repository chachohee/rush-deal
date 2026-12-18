package com.rushcrew.order_service.infrastructure.persistence.saga.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.rushcrew.order_service.domain.enums.SagaStatus;
import com.rushcrew.order_service.domain.model.saga.SagaInstance;

import jakarta.persistence.LockModeType;

public interface SagaInstanceJpaRepository extends JpaRepository<SagaInstance, UUID> {

	@Query("SELECT s.sagaId FROM SagaInstance s WHERE s.status = :status AND s.createdAt < :before ORDER BY s.createdAt")
	List<UUID> findIdsByStatusAndCreatedAtBefore(
		@Param("status") SagaStatus status,
		@Param("before") Instant before,
		Pageable pageable
	);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM SagaInstance s WHERE s.sagaId = :sagaId")
	Optional<SagaInstance> findByIdForUpdate(@Param("sagaId") UUID sagaId);
}

package com.rushcrew.order_service.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.rushcrew.order_service.domain.model.saga.SagaInstance;

public interface SagaInstancePort {

	SagaInstance save(SagaInstance sagaInstance);

	/** 시작한 지 오래됐는데 아직 RUNNING인 Saga */
	List<UUID> findRunningSagaIdsCreatedBefore(Instant createdBefore, int limit);

	/** 이벤트 처리와 복구 스케줄러가 같은 Saga를 동시에 바꾸지 않도록 잠근다. */
	SagaInstance findByIdForUpdate(UUID sagaId);
}

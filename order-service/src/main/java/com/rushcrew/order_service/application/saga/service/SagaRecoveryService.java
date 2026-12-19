package com.rushcrew.order_service.application.saga.service;

import com.rushcrew.order_service.global.advice.OrderErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.rushcrew.order_service.application.port.out.MetricsPort;
import com.rushcrew.order_service.application.port.out.SagaInstancePort;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 오래 멈춰 있는 주문 생성 Saga를 찾아 되돌린다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SagaRecoveryService {

	private static final int BATCH_SIZE = 100;

	private final SagaInstancePort sagaInstancePort;
	private final SagaStateService sagaStateService;
	private final MetricsPort metricsPort;

	public void recoverTimedOutSagas(Duration timeout) {
		List<UUID> sagaIds = sagaInstancePort.findRunningSagaIdsCreatedBefore(
			Instant.now().minus(timeout), BATCH_SIZE);

		for (UUID sagaId : sagaIds) {
			try {
				if (sagaStateService.failAndCompensate(
					sagaId, OrderErrorCode.ORDER_PROCESSING_TIMEOUT.getMessage())) {
					metricsPort.recordSagaTimeout();
				}
			} catch (Exception e) {
				// RUNNING으로 남겨 다음 주기에 다시 시도한다.
				log.error("[Saga-{}] 시간 초과 복구 실패", sagaId, e);
				metricsPort.recordSagaRecoveryFailure();
			}
		}
	}
}

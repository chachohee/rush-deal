package com.rushcrew.order_service.infrastructure.scheduler;

import java.time.Duration;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.rushcrew.order_service.application.saga.service.SagaRecoveryService;

import lombok.RequiredArgsConstructor;

/** 시작한 지 10분이 지나도 끝나지 않은 Saga를 주기적으로 복구한다. */
@Component
@RequiredArgsConstructor
public class SagaRecoveryScheduler {

	private static final Duration SAGA_TIMEOUT = Duration.ofMinutes(10);

	private final SagaRecoveryService sagaRecoveryService;

	@Scheduled(fixedDelay = 60_000)
	public void recoverTimedOutSagas() {
		sagaRecoveryService.recoverTimedOutSagas(SAGA_TIMEOUT);
	}
}

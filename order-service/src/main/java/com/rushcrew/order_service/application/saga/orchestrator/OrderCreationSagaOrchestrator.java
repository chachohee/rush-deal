package com.rushcrew.order_service.application.saga.orchestrator;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.CreateOrderCommand;
import com.rushcrew.order_service.application.saga.dto.OrderCreationSagaData;
import com.rushcrew.order_service.application.saga.dto.SagaContext;
import com.rushcrew.order_service.application.saga.dto.SagaStepResult;
import com.rushcrew.order_service.application.saga.service.SagaStateService;
import com.rushcrew.order_service.application.saga.step.UsePointStep;
import com.rushcrew.order_service.application.saga.step.ValidateStockStep;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 주문 생성 Saga: 검증 → 포인트 사용 → 재고 예약 요청 (이후는 이벤트로 이어진다)
 *
 * 다른 서비스를 호출하는 동안에는 트랜잭션을 열지 않는다. 단계별 기록은 SagaStateService가 커밋한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderCreationSagaOrchestrator {

	private final ValidateStockStep validateStockStep;
	private final UsePointStep usePointStep;
	private final SagaStateService sagaStateService;

	public UUID execute(CreateOrderCommand command) {
		OrderCreationSagaData data = OrderCreationSagaData.builder()
			.command(command)
			.orderId(UUID.randomUUID())
			.queueToken(command.queueToken())
			.build();

		UUID sagaId = sagaStateService.start(data);
		SagaContext context = SagaContext.builder().sagaId(sagaId).userId(command.userId()).build();
		log.info("[Saga-{}] Saga 시작 (userId={}, orderId={})", sagaId, command.userId(), data.getOrderId());

		try {
			throwIfFailed(validateStockStep.execute(context, data));
			sagaStateService.beforeUsePoint(sagaId, data);
			throwIfFailed(usePointStep.execute(context, data));
			sagaStateService.requestStock(sagaId, data);
			return sagaId;
		} catch (RuntimeException e) {
			compensate(sagaId, e);
			throw e;
		}
	}

	private void compensate(UUID sagaId, RuntimeException cause) {
		try {
			sagaStateService.failAndCompensate(sagaId, reasonOf(cause));
		} catch (RuntimeException e) {
			// Saga가 RUNNING으로 남아 있으므로 복구 스케줄러가 다시 처리한다.
			log.error("[Saga-{}] 보상 요청 실패, 복구 스케줄러가 다시 시도합니다.", sagaId, e);
		}
	}

	private void throwIfFailed(SagaStepResult result) {
		if (!result.isFailure()) {
			return;
		}
		if (result.getErrorCode() != null) {
			throw new BusinessException(result.getErrorCode());
		}
		throw new IllegalStateException(result.getErrorMessage());
	}

	private String reasonOf(RuntimeException e) {
		return e instanceof BusinessException be && be.getErrorCode() != null
			? be.getErrorCode().getMessage()
			: String.valueOf(e.getMessage());
	}
}

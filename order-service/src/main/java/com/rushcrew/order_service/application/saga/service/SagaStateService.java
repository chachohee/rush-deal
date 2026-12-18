package com.rushcrew.order_service.application.saga.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.port.out.MetricsPort;
import com.rushcrew.order_service.application.port.out.SagaInstancePort;
import com.rushcrew.order_service.application.saga.dto.OrderCreationSagaData;
import com.rushcrew.order_service.application.saga.dto.SagaContext;
import com.rushcrew.order_service.application.saga.dto.SagaStepResult;
import com.rushcrew.order_service.application.saga.step.RequestStockReservationStep;
import com.rushcrew.order_service.application.saga.step.UsePointStep;
import com.rushcrew.order_service.domain.enums.SagaStatus;
import com.rushcrew.order_service.domain.enums.SagaStepName;
import com.rushcrew.order_service.domain.model.saga.SagaInstance;
import com.rushcrew.order_service.global.advice.OrderErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Saga 진행 상황을 단계마다 따로 커밋한다.
 *
 * 전체를 한 트랜잭션으로 묶으면 실패했을 때 보상 이벤트까지 함께 롤백되고,
 * 포인트를 쓴 직후 서버가 죽으면 흔적이 남지 않아 복구할 수 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SagaStateService {

	private final SagaInstancePort sagaInstancePort;
	private final UsePointStep usePointStep;
	private final RequestStockReservationStep requestStockReservationStep;
	private final MetricsPort metricsPort;

	@Transactional
	public UUID start(OrderCreationSagaData data) {
		SagaInstance saga = SagaInstance.create(SagaStepName.CREATE_ORDER.name(), data.getCommand().userId());
		saga.saveData(data);
		sagaInstancePort.save(saga);
		return saga.getSagaId();
	}

	/** 검증을 마친 값(구매 제한 수량)을 저장하고, 포인트를 쓰기 전에 "쓰는 중"이라고 먼저 남긴다. */
	@Transactional
	public void beforeUsePoint(UUID sagaId, OrderCreationSagaData data) {
		SagaInstance saga = sagaInstancePort.findByIdForUpdate(sagaId);
		saga.saveData(data);
		saga.addStep(SagaStepName.VALIDATE_STOCK, SagaStatus.COMPLETED);
		if (data.hasPointUsage()) {
			saga.addStep(SagaStepName.USE_POINT, SagaStatus.RUNNING);
		}
		sagaInstancePort.save(saga);
	}

	/** 포인트 사용 완료 기록과 재고 예약 요청을 한 번에 커밋한다. */
	@Transactional
	public void requestStock(UUID sagaId, OrderCreationSagaData data) {
		SagaInstance saga = sagaInstancePort.findByIdForUpdate(sagaId);
		if (saga.isFailed()) {
			// 포인트 응답이 아주 늦어 그 사이 복구 스케줄러가 이미 정리한 경우
			throw new BusinessException(OrderErrorCode.POINT_SERVICE_ERROR);
		}
		saga.completeStep(SagaStepName.USE_POINT);

		SagaStepResult result = requestStockReservationStep.execute(SagaContext.restore(saga), data);
		if (result.isFailure()) {
			throw new IllegalStateException(result.getErrorMessage());
		}
		saga.addStep(SagaStepName.REQUEST_STOCK_RESERVATION, SagaStatus.WAITING);
		sagaInstancePort.save(saga);
	}

	/**
	 * 실행 중인 Saga를 실패로 끝내고, 시작했던 단계를 되돌린다.
	 * 포인트 사용과 재고 예약은 결과를 확인하지 못했더라도 되돌리기를 요청한다.
	 * 받는 쪽은 되돌릴 것이 없으면 무시한다.
	 *
	 * @return 이번 호출로 실패 처리했으면 true, 이미 끝난 Saga면 false
	 */
	@Transactional
	public boolean failAndCompensate(UUID sagaId, String reason) {
		SagaInstance saga = sagaInstancePort.findByIdForUpdate(sagaId);
		if (saga.isCompleted() || saga.isFailed()) {
			return false;
		}

		OrderCreationSagaData data = saga.restoreData();
		SagaContext context = SagaContext.restore(saga);

		if (data != null && saga.hasStep(SagaStepName.REQUEST_STOCK_RESERVATION)) {
			requestStockReservationStep.compensate(context, data);
			saga.addStep(SagaStepName.REQUEST_STOCK_RESERVATION_COMPENSATE, SagaStatus.COMPLETED);
		}
		if (data != null && saga.hasStep(SagaStepName.USE_POINT)) {
			usePointStep.compensate(context, data);
			saga.addStep(SagaStepName.USE_POINT_COMPENSATE, SagaStatus.COMPLETED);
		}

		saga.fail(reason);
		sagaInstancePort.save(saga);
		metricsPort.recordSagaFailure();
		log.warn("[Saga-{}] 실패 처리 및 보상 요청 완료: {}", sagaId, reason);
		return true;
	}
}

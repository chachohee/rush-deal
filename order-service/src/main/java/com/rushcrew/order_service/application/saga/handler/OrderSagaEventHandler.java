package com.rushcrew.order_service.application.saga.handler;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.rushcrew.order_service.application.port.out.MetricsPort;
import com.rushcrew.order_service.application.port.out.QueueEventPort;
import com.rushcrew.order_service.application.port.out.SagaInstancePort;
import com.rushcrew.order_service.application.saga.dto.OrderCreationSagaData;
import com.rushcrew.order_service.application.saga.dto.SagaContext;
import com.rushcrew.order_service.application.saga.step.CreateOrderStep;
import com.rushcrew.order_service.application.saga.step.RequestStockReservationStep;
import com.rushcrew.order_service.application.validator.PurchaseLimitValidator;
import com.rushcrew.order_service.domain.enums.SagaStatus;
import com.rushcrew.order_service.domain.enums.SagaStepName;
import com.rushcrew.order_service.domain.model.saga.SagaInstance;
import com.rushcrew.order_service.infrastructure.messaging.event.StockReservedEvent;
import com.rushcrew.order_service.infrastructure.messaging.event.StockRestoreFailedEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderSagaEventHandler {

	private final SagaInstancePort sagaInstancePort;
	private final RequestStockReservationStep requestStockReservationStep;
	private final CreateOrderStep createOrderStep;
	private final PurchaseLimitValidator purchaseLimitValidator;
	private final MetricsPort metricsPort;
	private final QueueEventPort queueEventPort;

	/** 재고가 예약됐으니 주문을 만든다. 실패하면 예외를 던지고, 보상은 호출한 쪽이 새 트랜잭션으로 한다. */
	@Transactional
	public void handleStockReserved(StockReservedEvent event) {
		SagaInstance saga = sagaInstancePort.findByIdForUpdate(UUID.fromString(event.sagaId()));
		if (saga.isCompleted()) {
			log.info("[Saga-{}] 이미 주문이 만들어진 Saga입니다.", event.sagaId());
			return;
		}

		SagaContext context = SagaContext.restore(saga);
		OrderCreationSagaData data = saga.restoreData();

		if (saga.isFailed()) {
			// 시간 초과 등으로 이미 실패 처리한 뒤 예약이 늦게 된 경우. 잡힌 재고를 돌려준다.
			log.warn("[Saga-{}] 실패한 Saga의 재고가 뒤늦게 예약되어 되돌립니다.", event.sagaId());
			requestStockReservationStep.compensate(context, data);
			return;
		}

		purchaseLimitValidator.validateWithLock(
			data.getCommand().userId(),
			data.getCommand().timeDealId(),
			data.getCommand().orderItems(),
			data.getLimitQuantity()
		);
		createOrderStep.execute(context, data, event);

		saga.addStep(SagaStepName.CREATE_ORDER, SagaStatus.COMPLETED);
		saga.complete(data.getOrderId());
		sagaInstancePort.save(saga);

		publishTokenRemoveEvent(data);
		metricsPort.recordSagaSuccess();
		log.info("[Saga-{}] 주문 생성 완료: orderId={}", event.sagaId(), data.getOrderId());
	}

	/* 토큰 만료 이벤트 발행 */
	private void publishTokenRemoveEvent(OrderCreationSagaData data) {
		try {
			if (data.getQueueToken() != null) {
				queueEventPort.publishTokenRemoveEvent(
					data.getCommand().userId(),
					data.getCommand().productId(),
					data.getQueueToken()
				);
				log.info("[Saga] 토큰 만료 이벤트 Outbox 저장 완료 - UserId: {}",
					data.getCommand().userId());
			} else {
				log.warn("[Saga] 토큰 정보가 없어 이벤트 발행 생략");
			}
		} catch (Exception e) {
			log.error("[Saga] 토큰 만료 이벤트 Outbox 저장 실패 (주문은 성공)", e);
		}
	}

	/** 재고를 되돌리지 못한 경우. 자동으로 해결할 수 없어 사람이 확인해야 한다. */
	@Transactional
	public void handleStockRestoreFailed(StockRestoreFailedEvent event) {
		log.error("[CRITICAL][Saga-{}] 재고 복구 실패 - 수동 확인 필요: orderId={}, stockIds={}, reason={}",
			event.sagaId(), event.orderId(), event.stockIds(), event.reason());
		metricsPort.recordSagaFailure();
	}
}

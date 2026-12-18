package com.rushcrew.order_service.infrastructure.scheduler;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.rushcrew.order_service.application.command.dto.command.CancelOrderCommand;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.application.command.usecase.CancelOrderUseCase;
import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.model.order.Order;

import lombok.extern.slf4j.Slf4j;

/**
 * 결제하지 않고 오래 둔 PENDING 주문을 자동으로 취소해 포인트와 재고를 돌려준다.
 * 기준 시간은 재고 예약 유효 시간과 같은 15분이며 order.pending-timeout-minutes로 바꿀 수 있다.
 */
@Slf4j
@Component
public class PendingOrderTimeoutScheduler {

	private static final int BATCH_SIZE = 100;

	private final OrderCommandPort orderCommandPort;
	private final CancelOrderUseCase cancelOrderUseCase;
	private final long timeoutMinutes;

	public PendingOrderTimeoutScheduler(
		OrderCommandPort orderCommandPort,
		CancelOrderUseCase cancelOrderUseCase,
		@Value("${order.pending-timeout-minutes:15}") long timeoutMinutes
	) {
		this.orderCommandPort = orderCommandPort;
		this.cancelOrderUseCase = cancelOrderUseCase;
		this.timeoutMinutes = timeoutMinutes;
	}

	@Scheduled(fixedDelay = 60_000)
	public void cancelTimedOutPendingOrders() {
		Instant threshold = Instant.now().minus(timeoutMinutes, ChronoUnit.MINUTES);
		int totalCancelled = 0;
		int cancelled;

		do {
			// 취소한 주문은 조회 조건에서 빠지므로 항상 첫 페이지를 읽는다. 페이지를 넘기면 그만큼 건너뛰게 된다.
			List<Order> orders = orderCommandPort.findTimedOutPendingOrders(
				OrderStatus.PENDING, threshold, PageRequest.of(0, BATCH_SIZE));
			cancelled = (int) orders.stream().filter(this::cancel).count();
			totalCancelled += cancelled;
		} while (cancelled > 0); // 하나도 취소하지 못했으면 남은 건은 다음 주기에 다시 시도한다.

		if (totalCancelled > 0) {
			log.info("결제하지 않은 주문 {}건을 자동 취소했습니다.", totalCancelled);
		}
	}

	private boolean cancel(Order order) {
		try {
			cancelOrderUseCase.cancelOrder(CancelOrderCommand.ofSystem(
				order.getOrderId(), order.getUserId(), "결제 시간 초과로 자동 취소 (%d분)".formatted(timeoutMinutes)));
			return true;
		} catch (Exception e) {
			log.error("자동 취소 실패: orderId={}", order.getOrderId(), e);
			return false;
		}
	}
}

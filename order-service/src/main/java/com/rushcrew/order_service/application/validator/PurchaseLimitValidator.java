package com.rushcrew.order_service.application.validator;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.CreateOrderCommand;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.global.advice.OrderErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseLimitValidator {

	private final OrderCommandPort orderCommandPort;

	/** 주문 접수 시 빠르게 거른다. 동시에 들어온 주문은 주문을 만들 때 잠금을 걸고 다시 확인한다. */
	public void validate(
		Long userId,
		UUID timeDealId,
		List<CreateOrderCommand.OrderItemCommand> items,
		Long limitQuantity
	) {
		if (limitQuantity == null) {
			return;
		}
		long requested = items.stream().mapToLong(CreateOrderCommand.OrderItemCommand::quantity).sum();
		long ordered = orderCommandPort.getOrderedQuantity(userId, timeDealId);

		if (ordered + requested > limitQuantity) {
			log.warn("구매 제한 초과: userId={}, timeDealId={}, 기존={}, 요청={}, 제한={}",
				userId, timeDealId, ordered, requested, limitQuantity);
			throw new BusinessException(OrderErrorCode.PURCHASE_LIMIT_EXCEEDED);
		}
	}

	/** 같은 사용자의 같은 타임딜 주문을 한 건씩 처리하도록 잠근 뒤 확인한다. 트랜잭션 안에서 호출해야 한다. */
	public void validateWithLock(
		Long userId,
		UUID timeDealId,
		List<CreateOrderCommand.OrderItemCommand> items,
		Long limitQuantity
	) {
		if (limitQuantity == null) {
			return;
		}
		orderCommandPort.lockPurchase(userId, timeDealId);
		validate(userId, timeDealId, items, limitQuantity);
	}
}

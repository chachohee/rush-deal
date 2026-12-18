package com.rushcrew.order_service.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;

import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.model.order.Order;

public interface OrderCommandPort {

	/** 이 사용자가 이 타임딜에서 주문한 수량 (결제 대기 중인 주문 포함, 취소·환불 제외) */
	long getOrderedQuantity(Long userId, UUID timeDealId);

	/** 같은 사용자가 같은 타임딜을 동시에 주문할 때 한 건씩 처리하도록, 트랜잭션이 끝날 때까지 잠근다. */
	void lockPurchase(Long userId, UUID timeDealId);

	Order save(Order order);

	Optional<Order> findById(UUID uuid);

	/** 상태를 바꿀 때 사용한다. 결제·취소·환불이 동시에 와도 하나씩 처리되도록 주문 행을 잠근다. */
	Optional<Order> findByIdForUpdate(UUID orderId);

	List<UUID> findAutoConfirmTargetIds(Instant now);

	List<Order> findTimedOutPendingOrders(OrderStatus orderStatus, Instant timeoutThreshold, PageRequest of);
}

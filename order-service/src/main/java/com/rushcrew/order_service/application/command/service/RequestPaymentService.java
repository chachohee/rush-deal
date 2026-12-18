package com.rushcrew.order_service.application.command.service;

import org.springframework.stereotype.Service;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.RequestPaymentCommand;
import com.rushcrew.order_service.application.command.dto.result.RequestPaymentResult;
import com.rushcrew.order_service.application.command.usecase.RequestPaymentUseCase;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.application.port.out.PaymentPort;
import com.rushcrew.order_service.application.port.out.PaymentPort.PreparedPayment;
import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.model.order.Order;
import com.rushcrew.order_service.global.advice.OrderErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 결제를 시작한다.
 *
 * 여기서는 결제창에 필요한 번호만 받아 온다. 주문이 PAID가 되는 것은 실제 결제가 확인되어
 * payment.completed 이벤트가 왔을 때다. 포인트로 전액을 낸 주문은 결제창 없이 바로 완료한다.
 *
 * 다른 서비스 응답을 기다리는 동안 DB 연결을 잡고 있지 않도록 트랜잭션을 걸지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequestPaymentService implements RequestPaymentUseCase {

	private final OrderCommandPort orderCommandPort;
	private final PaymentPort paymentPort;
	private final CompletePaymentService completePaymentService;

	@Override
	public RequestPaymentResult requestPayment(RequestPaymentCommand command) {
		Order order = orderCommandPort.findById(command.orderId())
			.orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));

		if (!order.isOwnedBy(command.userId())) {
			throw new BusinessException(OrderErrorCode.ORDER_ACCESS_DENIED);
		}
		if (!order.canPay()) {
			throw new BusinessException(OrderErrorCode.ORDER_CANNOT_PAY);
		}

		if (order.getFinalAmount().signum() == 0) {
			if (!completePaymentService.completePayment(order.getOrderId())) {
				throw new BusinessException(OrderErrorCode.ORDER_CANNOT_PAY);
			}
			return RequestPaymentResult.builder()
				.orderId(order.getOrderId())
				.orderStatus(OrderStatus.PAID.name())
				.paymentAmount(order.getFinalAmount())
				.build();
		}

		PreparedPayment payment = paymentPort.preparePayment(order.getOrderId(), order.getFinalAmount());
		log.info("결제 준비 완료: orderId={}, paymentId={}", order.getOrderId(), payment.paymentId());

		return RequestPaymentResult.builder()
			.orderId(order.getOrderId())
			.orderStatus(order.getStatus().name())
			.paymentAmount(order.getFinalAmount())
			.paymentId(payment.paymentId())
			.portOnePaymentId(payment.portOnePaymentId())
			.build();
	}
}

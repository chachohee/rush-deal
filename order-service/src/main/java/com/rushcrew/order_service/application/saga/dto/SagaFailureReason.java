package com.rushcrew.order_service.application.saga.dto;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.global.advice.OrderErrorCode;

/** Saga에 남기는 실패 이유. 주문 화면에 그대로 보이므로 내부 오류 내용은 담지 않는다. */
public final class SagaFailureReason {

	private SagaFailureReason() {
	}

	public static String of(Exception e) {
		// BusinessException은 getMessage()가 항상 null이라 ErrorCode에서 꺼내야 한다
		return e instanceof BusinessException be && be.getErrorCode() != null
			? be.getErrorCode().getMessage()
			: OrderErrorCode.ORDER_PROCESSING_FAILED.getMessage();
	}
}

package com.rushcrew.payment_service.domain.exception;

import com.rushcrew.common.global.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@RequiredArgsConstructor
public enum PaymentErrorCode implements ErrorCode {
    INVALID_PAYMENT(HttpStatus.FORBIDDEN, "INVALID_PAYMENT", "존재하지 않는 결제 내역입니다."),
    FAILED_VERIFYING_PAYMENT(HttpStatus.BAD_REQUEST, "FAILED_VERIFYING_PAYMENT", "결제 내역을 확인하지 못했습니다."),
    NOT_COMPLETED_PAYMENT(HttpStatus.BAD_REQUEST, "NOT_COMPLETED_PAYMENT", "결제가 완료되지 않았습니다."),
    NOT_FOUND_PORTONE_ID(HttpStatus.NOT_FOUND, "NOT_FOUND_PORTONE_ID", "결제 정보를 찾을 수 없습니다."),
    NOT_FOUND_PAYMENT_TRANSACTION(HttpStatus.NOT_FOUND, "NOT_FOUND_PAYMENT_TRANSACTION", "결제 내역을 찾을 수 없습니다."),
    FAILED_CANCEL_PAYMENT(HttpStatus.BAD_REQUEST, "FAILED_CANCEL_PAYMENT", "결제를 취소하지 못했습니다. 잠시 후 다시 시도해주세요."),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "주문 정보를 찾을 수 없습니다."),
    ORDER_NOT_PAYABLE(HttpStatus.CONFLICT, "ORDER_NOT_PAYABLE", "결제할 수 있는 상태의 주문이 아닙니다."),
    ORDER_SERVICE_ERROR(HttpStatus.SERVICE_UNAVAILABLE, "ORDER_SERVICE_ERROR", "주문 정보를 확인하지 못했습니다. 잠시 후 다시 시도해주세요."),
    ALREADY_PAID(HttpStatus.CONFLICT, "ALREADY_PAID", "이미 결제가 완료된 주문입니다."),
    INVALID_WEBHOOK(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK", "웹훅 서명이 올바르지 않습니다."),
    AMOUNT_MISMATCH(HttpStatus.BAD_REQUEST, "AMOUNT_MISMATCH", "결제 금액이 주문 금액과 일치하지 않습니다.");

    private final HttpStatus httpStatus;
    private final String name;
    private final String message;

    @Override
    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getMessage() {
        return message;
    }
}

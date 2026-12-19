package com.rushcrew.queue.common;

import com.rushcrew.common.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum QueueErrorCode implements ErrorCode {

    NOT_FOUND(HttpStatus.NOT_FOUND,  "NOT_FOUND", "요청한 리소스를 찾을 수 없습니다."),
    POLICY_NOT_FOUND(HttpStatus.NOT_FOUND, "POLICY_NOT_FOUND", "대기열 정책을 찾을 수 없습니다."),
    POLICY_ALREADY_EXISTS(HttpStatus.CONFLICT,  "POLICY_ALREADY_EXISTS", "해당 상품에 대한 대기열 정책이 이미 존재합니다."),
    FORBIDDEN_ACCESS(HttpStatus.FORBIDDEN, "FORBIDDEN_ACCESS", "접근 권한이 없습니다."),
    POLICY_ALREADY_DELETED(HttpStatus.NOT_FOUND, "POLICY_ALREADY_DELETED", "이미 삭제된 대기열 정책입니다."),
    ROLE_NOT_EXISTS(HttpStatus.NOT_FOUND, "ROLE_NOT_EXISTS", "유효하지 않은 권한입니다."),
    QUEUE_TOKEN_NOT_AVAILABLE(HttpStatus.NOT_FOUND, "QUEUE_TOKEN_NOT_AVAILABLE", "대기열 입장 정보가 만료되었습니다."),
    ACTIVE_QUEUE_FULL(HttpStatus.SERVICE_UNAVAILABLE, "ACTIVE_QUEUE_FULL", "활성 큐 용량 초과로 현재 요청을 처리할 수 없습니다."),
    NO_TOKEN_TO_ACTIVATE(HttpStatus.SERVICE_UNAVAILABLE, "NO_TOKEN_TO_ACTIVATE", "활성 큐로 이동시킬 토큰이 없습니다."),
    USER_ALREADY_IN_WAITING_QUEUE(HttpStatus.CONFLICT, "USER_ALREADY_IN_WAITING_QUEUE", "이미 대기열에 들어가 있습니다."),
    TOKEN_OWNER_NOT_MATCH(HttpStatus.NOT_FOUND, "TOKEN_OWNER_NOT_MATCH", "대기열 입장 정보를 확인할 수 없습니다."),
    QUEUE_TOKEN_EXPIRED(HttpStatus.SERVICE_UNAVAILABLE, "QUEUE_TOKEN_EXPIRED", "대기열 입장 정보가 만료되었습니다."),
    NO_TIMEDEAL_PRODUCT(HttpStatus.NOT_FOUND, "NO_TIMEDEAL_PRODUCT", "지금은 대기열에 들어갈 수 없는 상품입니다."),
    PRODUCT_SOLD_OUT(HttpStatus.SERVICE_UNAVAILABLE, "PRODUCT_SOLD_OUT", "품절된 상품입니다."),
    INVALID_MAX_CAPACITY(HttpStatus.BAD_REQUEST, "INVALID_MAX_CAPACITY", "최대 허용 인원은 1명 이상이어야 합니다."),
    INVALID_LIMIT_SIZE(HttpStatus.BAD_REQUEST, "INVALID_LIMIT_SIZE", "활성화 당 허용 인원은 1명 이상이어야 합니다."),
    LIMIT_SIZE_EXCEEDS_CAPACITY(HttpStatus.BAD_REQUEST, "LIMIT_SIZE_EXCEEDS_CAPACITY", "활성화 당 허용 인원은 최대 허용 인원보다 많을 수 없습니다."),
    INVALID_QUEUE_GAP(HttpStatus.BAD_REQUEST, "INVALID_QUEUE_GAP", "활성 체크 주기는 1초 이상이어야 합니다."),
    INVALID_TTL(HttpStatus.BAD_REQUEST, "INVALID_TTL", "토큰 TTL은 60초 이상이어야 합니다."),
    PERIOD_REQUIRED(HttpStatus.BAD_REQUEST, "PERIOD_REQUIRED", "시작 시간과 종료 시간을 입력해주세요."),
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "INVALID_PERIOD", "종료 시간은 시작 시간보다 빠를 수 없습니다.")


    ;


    private final HttpStatus status;
    private final String name;
    private final String message;

    QueueErrorCode(HttpStatus status, String name, String message) {
        this.status = status;
        this.name = name;
        this.message = message;
    }

    @Override
    public HttpStatus getHttpStatus() {
        return status;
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

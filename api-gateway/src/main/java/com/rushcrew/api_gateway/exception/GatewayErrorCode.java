package com.rushcrew.api_gateway.exception;

import com.rushcrew.common.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum GatewayErrorCode implements ErrorCode {

    // Gateway 관련 에러
    GATEWAY_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "GATEWAY-001", "서버 응답이 늦어지고 있습니다. 잠시 후 다시 시도해주세요."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "GATEWAY-002", "일시적으로 서비스를 이용할 수 없습니다. 잠시 후 다시 시도해주세요."),

    // 인증 관련 에러
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "AUTH-001", "로그인이 만료되었습니다. 다시 로그인해주세요."),
    TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "AUTH-002", "로그인 정보가 올바르지 않습니다. 다시 로그인해주세요."),
    TOKEN_SIGNATURE_INVALID(HttpStatus.UNAUTHORIZED, "AUTH-003", "로그인 정보가 올바르지 않습니다. 다시 로그인해주세요."),
    TOKEN_MISSING(HttpStatus.UNAUTHORIZED, "AUTH-004", "로그인이 필요합니다."),
    TOKEN_BLACKLISTED(HttpStatus.UNAUTHORIZED, "AUTH-005", "로그아웃되었거나 사용할 수 없는 로그인입니다. 다시 로그인해주세요."),

    // 일반 에러
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "COMMON-001", "서버 내부 오류가 발생했습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "COMMON-003", "요청한 경로를 찾을 수 없습니다."),
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "COMMON-002", "잘못된 요청입니다.");



    private final HttpStatus httpStatus;
    private final String name;
    private final String message;
}

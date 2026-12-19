package com.rushcrew.order_service.application.saga.dto;

import com.rushcrew.common.global.error.ErrorCode;

import lombok.*;

@Getter
public class SagaStepResult {
	private final boolean success;
	private final ErrorCode errorCode;

	private SagaStepResult(boolean success, ErrorCode errorCode) {
		this.success = success;
		this.errorCode = errorCode;
	}

	public static SagaStepResult success() {
		return new SagaStepResult(true, null);
	}

	public static SagaStepResult failure(ErrorCode errorCode) {
		return new SagaStepResult(false, errorCode);
	}

	public boolean isFailure() {
		return !success;
	}
}

package com.rushcrew.order_service.presentation.api.query;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.rushcrew.common.dto.ApiResponse;
import com.rushcrew.order_service.application.query.dto.OrderSagaResult;
import com.rushcrew.order_service.application.query.usecase.GetOrderSagaUseCase;

import com.rushcrew.order_service.global.security.model.UserDetailsImpl;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderSagaQueryController {

	private final GetOrderSagaUseCase getOrderSagaUseCase;

	@GetMapping("/saga/{sagaId}")
	@PreAuthorize("hasAnyRole('USER', 'SELLER', 'MASTER')")
	public ApiResponse<OrderSagaResult> getSaga(
		@PathVariable UUID sagaId,
		@AuthenticationPrincipal UserDetailsImpl userDetails
	) {
		return ApiResponse.success(
			getOrderSagaUseCase.getSaga(sagaId, userDetails.userId(), userDetails.role())
		);
	}
}

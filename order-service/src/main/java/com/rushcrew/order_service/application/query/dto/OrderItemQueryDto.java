package com.rushcrew.order_service.application.query.dto;

import java.util.UUID;

import lombok.Builder;

@Builder
public record OrderItemQueryDto(
	UUID orderItemId,
	String productName,
	String optionName,
	Long quantity,
	Long unitPrice,
	Long discountPrice,
	Long subtotal
) {}

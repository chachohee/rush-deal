package com.rushcrew.order_service.application.query.dto;

public record SellerOrderSummary(
	long totalOrders,
	Long totalRevenue,
	long ordersLast7Days,
	Long revenueLast7Days
) {}

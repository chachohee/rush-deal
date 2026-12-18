package com.rushcrew.order_service.infrastructure.client.point;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import com.rushcrew.order_service.infrastructure.client.point.dto.UsePointRequest;

@FeignClient(name = "user-service")
public interface PointFeignClient {

	/* 포인트 사용 */
	@PostMapping("/api/v1/points/use")
	void usePoint(@RequestBody UsePointRequest request);
}

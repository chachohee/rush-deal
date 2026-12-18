package com.rushcrew.order_service.infrastructure.config;

import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import feign.Logger;
import feign.Request;
import feign.RequestInterceptor;
import feign.Retryer;
import jakarta.servlet.http.HttpServletRequest;

@Configuration
public class FeignConfig {

	private static final String[] PROPAGATED_HEADERS = {
		"X-User-Id", "X-User-Role", "X-User-Email", "X-Queue-Token"
	};

	/**
	 * 게이트웨이가 주입한 사용자 헤더를 다운스트림 Feign 호출에 전파.
	 * 없으면 timedeal-service / payment-service 의 @PreAuthorize 가 403 처리.
	 */
	@Bean
	public RequestInterceptor headerForwardingInterceptor() {
		return template -> {
			ServletRequestAttributes attrs =
				(ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
			if (attrs == null) return;
			HttpServletRequest req = attrs.getRequest();
			for (String h : PROPAGATED_HEADERS) {
				String v = req.getHeader(h);
				if (v != null && !v.isBlank()) {
					template.header(h, v);
				}
			}
		};
	}

	@Bean
	public Logger.Level feignLoggerLevel() {
		return Logger.Level.BASIC;
	}

	@Bean
	public Request.Options requestOptions() {
		return new Request.Options(
			5, TimeUnit.SECONDS,   // connect timeout
			10, TimeUnit.SECONDS,  // read timeout
			true                  // follow redirects
		);
	}

	@Bean
	public Retryer retryer() {
		return new Retryer.Default(
			1000,   // period (ms)
			2000,   // maxPeriod (ms)
			3       // maxAttempts
		);
	}
}

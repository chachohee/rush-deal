package com.rushcrew.payment_service.presentation;

import com.rushcrew.payment_service.application.PaymentService;
import com.rushcrew.payment_service.presentation.dto.request.CancelPaymentRequest;
import com.rushcrew.payment_service.presentation.dto.response.PaymentResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 서비스끼리만 쓰는 API. 게이트웨이는 /internal 경로를 밖으로 열지 않는다. */
@RestController
@RequestMapping("/internal/v1/payments")
@RequiredArgsConstructor
public class InternalPaymentController {

    private final PaymentService paymentService;

    @PostMapping("/orders/{orderId}/cancel")
    public PaymentResponse cancelByOrder(
            @PathVariable("orderId") UUID orderId,
            @Valid @RequestBody CancelPaymentRequest request
    ) {
        return PaymentResponse.from(paymentService.cancelPaymentByOrderId(orderId, request.cancelReason()));
    }
}

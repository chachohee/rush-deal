package com.rushcrew.user_service.point.domain.service;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.user_service.point.domain.entity.PointHistory;
import com.rushcrew.user_service.point.domain.repository.PointHistoryQueryRepository;
import com.rushcrew.user_service.point.domain.vo.OrderId;
import com.rushcrew.user_service.point.domain.vo.Point;
import com.rushcrew.user_service.point.domain.vo.SagaId;
import com.rushcrew.user_service.point.domain.vo.UserId;
import com.rushcrew.user_service.point.exception.PointErrorCode;

public class PointDomainService {

    private final PointHistoryQueryRepository queryRepository;

    public PointDomainService(PointHistoryQueryRepository pointHistoryQueryRepository) {
        this.queryRepository = pointHistoryQueryRepository;
    }

    // 적립 대기 포인트 생성
    public PointHistory createPendingEarnHistory(
        UserId userId,
        OrderId orderId,
        SagaId sagaId,
        Point amount
    ) {
        // 1. 현재 잔액 조회
        Point currentBalance = getCurrentBalance(userId);

        // 2. 적립 대기 이력 생성
        return PointHistory.createPendingEarn(
            userId,
            orderId,
            amount,
            currentBalance,
            sagaId
        );
    }

    // 포인트 사용 대기 이력 생성
    public PointHistory createPendingUseHistory(
        UserId userId,
        OrderId orderId,
        SagaId sagaId,
        Point amount
    )
    {
        // 1. 중복 사용 검증
        validateNotAlreadyUsed(orderId);

        // 2. 현재 잔액 조회
        Point currentBalance = getCurrentBalance(userId);

        // 3. 사용 이력 생성
        return PointHistory.createPendingUse(
            userId,
            orderId,
            amount,
            currentBalance,
            sagaId

        );
    }

    // 중복 사용 검증
    private void validateNotAlreadyUsed(OrderId orderId) {
        if (queryRepository.existsHistoryByOrderId(orderId.getId())) {
            throw new BusinessException(PointErrorCode.DUPLICATE_ORDER_PROCESSING);
        }
    }

    // 현재 잔액 조회
    private Point getCurrentBalance(UserId userId) {
        return queryRepository
            .findLatestByUserId(userId.getId())
            .map(PointHistory::getBalanceAfter)
            .orElse(Point.zero());
    }

}

package com.rushcrew.user_service.point.application;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.user_service.point.application.command.CreatePendingPointCommand;
import com.rushcrew.user_service.point.application.command.RefundPointCommand;
import com.rushcrew.user_service.point.application.command.UsePointCommand;
import com.rushcrew.user_service.point.domain.entity.PointHistory;
import com.rushcrew.user_service.point.domain.enums.PointType;
import com.rushcrew.user_service.point.domain.repository.PointHistoryQueryRepository;
import com.rushcrew.user_service.point.domain.repository.PointHistoryRepository;
import com.rushcrew.user_service.point.domain.service.PointDomainService;
import com.rushcrew.user_service.point.domain.vo.OrderId;
import com.rushcrew.user_service.point.domain.vo.Point;
import com.rushcrew.user_service.point.domain.vo.SagaId;
import com.rushcrew.user_service.point.domain.vo.UserId;
import com.rushcrew.user_service.point.exception.PointErrorCode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class PointService {

    private static final int CONFIRM_PERIOD_DAYS = 7;
    private static final int CONFIRM_USER_LIMIT = 1000;

    private final RedissonClient redissonClient;
    private final PointDomainService pointDomainService;
    private final PointHistoryRepository pointHistoryRepository;
    private final PointHistoryQueryRepository pointHistoryQueryRepository;
    private final TransactionTemplate transactionTemplate;

    // 결제 금액 대비 적립률(%)
    @Value("${point.earn-rate-percent:1}")
    private long earnRatePercent;

    // 구매 확정 시 결제 금액의 일부를 예비 적립 (같은 주문의 이벤트가 다시 와도 한 번만)
    public void createPendingPoint(CreatePendingPointCommand command) {
        executeWithLock(command.userId(), () -> {
            if (pointHistoryQueryRepository.existsEarnHistoryForOrderId(command.orderId())) {
                log.info("이미 적립 처리된 주문: orderId={}", command.orderId());
                return;
            }

            // 정수끼리 계산하고 1원 미만은 버린다
            long earnAmount = Math.multiplyExact(command.amount(), earnRatePercent) / 100;
            if (earnAmount <= 0) {
                log.info("적립할 포인트 없음: orderId={}", command.orderId());
                return;
            }

            pointHistoryRepository.save(pointDomainService.createPendingEarnHistory(
                UserId.of(command.userId()),
                OrderId.of(command.orderId()),
                SagaId.of(command.sagaId()),
                Point.of(earnAmount)
            ));
        });
    }

    // 주문 시 사용 포인트 대기 이력 생성
    public void usePoints(UsePointCommand command) {
        if (command.amount() == null || command.amount() <= 0) {
            throw new BusinessException(PointErrorCode.INVALID_POINT_AMOUNT);
        }

        executeWithLock(command.userId(), () ->
            pointHistoryRepository.save(pointDomainService.createPendingUseHistory(
                UserId.of(command.userId()),
                OrderId.of(command.orderId()),
                SagaId.of(command.sagaId()),
                Point.of(command.amount())
            ))
        );
    }

    // 주문 취소·환불 시 사용했던 포인트를 돌려준다 (같은 이벤트가 다시 와도 한 번만)
    public void refundUsedPoints(RefundPointCommand command) {
        executeWithLock(command.userId(), () -> {
            if (!pointHistoryQueryRepository
                .findByOrderIdAndType(command.orderId(), PointType.USE_CANCEL).isEmpty()) {
                log.info("이미 환불된 포인트: orderId={}", command.orderId());
                return;
            }

            List<PointHistory> used = pointHistoryQueryRepository.findByOrderIdAndType(
                command.orderId(), PointType.USE_PENDING);
            if (used.stream().anyMatch(h -> !h.isOwnedBy(UserId.of(command.userId())))) {
                throw new BusinessException(PointErrorCode.UNAUTHORIZED_POINT_ACCESS);
            }

            // 사용 이력이 없어도 0P 취소 이력을 남긴다.
            // 취소보다 늦게 도착한 사용 요청이 포인트를 깎아 버리는 것을 막기 위해서다.
            long refundAmount = used.stream().mapToLong(h -> h.getAmount().getAmount()).sum();

            pointHistoryRepository.save(PointHistory.createRefundConfirm(
                UserId.of(command.userId()),
                OrderId.of(command.orderId()),
                Point.of(refundAmount),
                getCurrentBalance(command.userId()).add(refundAmount),
                LocalDateTime.now(),
                SagaId.of(command.sagaId())
            ));

            log.info("포인트 환불 완료: orderId={}, amount={}", command.orderId(), refundAmount);
        });
    }

    // 배치: 7일 경과한 모든 예비 적립 포인트를 유저별로 확정 처리
    public void confirmExpiredPendingPoints() {
        LocalDateTime threshold = LocalDateTime.now().minusDays(CONFIRM_PERIOD_DAYS);

        for (Long userId : pointHistoryQueryRepository.findUserIdsWithPending(
            PointType.EARN_PENDING, threshold, CONFIRM_USER_LIMIT)) {
            try {
                executeWithLock(userId, () -> confirmPendingPoints(userId, threshold));
            } catch (Exception e) {
                // 한 명이 실패해도 나머지는 계속 처리하고, 실패한 유저는 다음 주기에 다시 시도한다
                log.error("포인트 확정 실패: userId={}", userId, e);
            }
        }
    }

    private void confirmPendingPoints(Long userId, LocalDateTime threshold) {
        List<PointHistory> pendingList = pointHistoryQueryRepository.findPendingHistories(
            userId, PointType.EARN_PENDING, threshold);
        if (pendingList.isEmpty()) {
            return;
        }

        LocalDateTime confirmTime = LocalDateTime.now();
        long sequence = 1000;
        Point currentBalance = getCurrentBalance(userId);

        List<PointHistory> confirmHistories = new ArrayList<>();
        List<UUID> processedIds = new ArrayList<>();

        for (PointHistory pending : pendingList) {
            currentBalance = currentBalance.add(pending.getAmount().getAmount());
            confirmHistories.add(PointHistory.createEarnConfirm(
                pending.getUserId(),
                pending.getOrderId(),
                pending.getAmount(),
                currentBalance,
                confirmTime.plusNanos(sequence),
                pending.getSagaId()
            ));
            processedIds.add(pending.getId());
            sequence += 1000;
        }

        pointHistoryRepository.saveAll(confirmHistories);
        pointHistoryQueryRepository.bulkUpdateToConfirmed(processedIds, confirmTime);
    }

    @Transactional(readOnly = true)
    public long getBalance(Long userId) {
        return getCurrentBalance(userId).getAmount();
    }

    private Point getCurrentBalance(Long userId) {
        return pointHistoryQueryRepository
            .findLatestByUserId(userId)
            .map(PointHistory::getBalanceAfter)
            .orElse(Point.zero());
    }

    // 유저별 락 안에서 트랜잭션을 열고 커밋까지 끝낸 뒤 락을 푼다.
    // 커밋 전에 락이 풀리면 다음 요청이 이전 잔액을 읽게 된다.
    private void executeWithLock(Long userId, Runnable businessLogic) {
        RLock lock = redissonClient.getLock("point:lock:" + userId);
        boolean locked = false;
        try {
            // 유지 시간을 정하지 않으면 작업이 끝날 때까지 Redisson 이 락을 연장한다
            locked = lock.tryLock(10, TimeUnit.SECONDS);
            if (!locked) {
                throw new BusinessException(PointErrorCode.LOCK_ACQUISITION_FAILED);
            }
            transactionTemplate.executeWithoutResult(status -> businessLogic.run());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("서버 인터럽트", e);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}

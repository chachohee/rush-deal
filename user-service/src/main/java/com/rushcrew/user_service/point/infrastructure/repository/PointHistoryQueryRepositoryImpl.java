package com.rushcrew.user_service.point.infrastructure.repository;

import static com.rushcrew.user_service.point.domain.entity.QPointHistory.pointHistory;

import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.rushcrew.user_service.point.domain.entity.PointHistory;
import com.rushcrew.user_service.point.domain.enums.PointType;
import com.rushcrew.user_service.point.domain.repository.PointHistoryQueryRepository;
import com.rushcrew.user_service.point.domain.vo.OrderId;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PointHistoryQueryRepositoryImpl
    implements PointHistoryQueryRepository {

    private final JPAQueryFactory queryFactory;

    @Override
    public boolean existsEarnHistoryForOrderId(String orderId) {
        return (
            queryFactory
                .selectOne()
                .from(pointHistory)
                .where(
                    pointHistory.orderId.eq(OrderId.of(orderId)),
                    pointHistory.type.in(
                        PointType.EARN_PENDING, PointType.EARN_CONFIRM, PointType.EARN_CANCEL)
                )
                .fetchFirst() != null
        );
    }

    @Override
    public boolean existsHistoryByOrderId(String orderId) {
        return (
            queryFactory
                .selectOne()
                .from(pointHistory)
                .where(pointHistory.orderId.eq(OrderId.of(orderId)))
                .fetchFirst() != null
        );
    }

    @Override
    public List<Long> findUserIdsWithPending(PointType type, LocalDateTime threshold, int limit) {
        return queryFactory
            .select(pointHistory.userId.id)
            .distinct()
            .from(pointHistory)
            .where(
                pointHistory.type.eq(type),
                pointHistory.createdAt.loe(threshold),
                pointHistory.confirmedAt.isNull()
            )
            .limit(limit)
            .fetch();
    }

    @Override
    public List<PointHistory> findPendingHistories(
        Long userId,
        PointType type,
        LocalDateTime threshold
    ) {
        return queryFactory
            .selectFrom(pointHistory)
            .where(
                pointHistory.userId.id.eq(userId),
                pointHistory.type.eq(type),
                pointHistory.createdAt.loe(threshold),
                pointHistory.confirmedAt.isNull()
            )
            .orderBy(pointHistory.createdAt.asc())
            .fetch();
    }

    @Override
    public Optional<PointHistory> findLatestByUserId(Long userId) {

        PointHistory result = queryFactory
            .selectFrom(pointHistory)
            .where(pointHistory.userId.id.eq(userId))
            .orderBy(
                Expressions.dateTimeTemplate(
                    LocalDateTime.class,
                    "GREATEST({0}, {1})",
                    pointHistory.confirmedAt,
                    pointHistory.createdAt
                ).desc()
            )
            .fetchFirst();

        return Optional.ofNullable(result);
    }


    @Override
    public void bulkUpdateToConfirmed(List<UUID> ids, LocalDateTime confirmTime) {
        if (ids.isEmpty()) return;

        queryFactory
            .update(pointHistory)
            .set(pointHistory.confirmedAt, confirmTime)
            .where(pointHistory.id.in(ids))
            .execute();
    }

	/**
	 * 특정 주문의 특정 타입 포인트 이력 조회
	 */
	@Override
	public List<PointHistory> findByOrderIdAndType(String orderId, PointType type) {
		return queryFactory
			.selectFrom(pointHistory)
			.where(
				pointHistory.orderId.id.eq(orderId),
				pointHistory.type.eq(type)
			)
			.orderBy(pointHistory.createdAt.asc())
			.fetch();
	}
}

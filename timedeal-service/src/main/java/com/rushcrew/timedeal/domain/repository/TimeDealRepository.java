package com.rushcrew.timedeal.domain.repository;

import com.rushcrew.timedeal.application.result.TimeDealForOrderResult;
import com.rushcrew.timedeal.application.result.TimeDealResult;
import com.rushcrew.timedeal.domain.entity.TimeDeal;
import com.rushcrew.timedeal.domain.entity.TimeDealProduct;
import com.rushcrew.timedeal.domain.vo.TimeDealStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface TimeDealRepository {

    void save(TimeDeal timeDeal);

    Optional<TimeDeal> findById(UUID timeDealId);

    Page<TimeDealResult> findNotEndedByStatus(TimeDealStatus status, Pageable pageable);

    Page<TimeDealResult> findAllByStatus(TimeDealStatus status, Pageable pageable);

    Optional<TimeDeal> findByIdAndStatusNot(UUID timeDealId, TimeDealStatus timeDealStatus);

    Optional<TimeDealProduct> findProductByProductId(UUID productId);

    Page<TimeDealResult> findAllBySellerId(Long sellerId, TimeDealStatus status, Pageable pageable);

    /**
     * 상태를 바꾸기 전에 타임딜 행을 잠근다. 다른 엔티티를 읽기 전에 호출해야 최신 값을 읽는다.
     * 여러 옵션이 동시에 팔릴 때 "모두 품절"인지 정확히 판단하려면 타임딜 단위로 잠가야 한다.
     */
    void lockByIds(Collection<UUID> timeDealIds);

    void lockByStockIds(Collection<UUID> stockIds);

    List<UUID> findIdsToStart(Instant now);

    List<UUID> findIdsToEnd(Instant now);

    List<TimeDeal> findAllById(List<UUID> idList);

    Optional<TimeDealForOrderResult> findForOrder(UUID timeDealId);
}

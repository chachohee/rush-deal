package com.rushcrew.timedeal.infrastructure.scheduler;

import com.rushcrew.timedeal.application.service.TimeDealService;
import com.rushcrew.timedeal.domain.port.TimeDealCache;
import com.rushcrew.timedeal.domain.port.TimeDealQueueKey;
import com.rushcrew.timedeal.domain.repository.TimeDealRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TimeDealScheduler {

    private final TimeDealCache timeDealCache;
    private final TimeDealService timeDealService;
    private final TimeDealRepository timeDealRepository;

    @Scheduled(fixedDelay = 1000)
    public void startScheduler() {
        List<String> ids = timeDealCache.getTimeDealIds(TimeDealQueueKey.START);
        if (ids.isEmpty()) {
            return;
        }
        timeDealService.startTimeDeals(ids);
        // 강제 종료 등으로 시작할 필요가 없는 타임딜도 지워야 1초마다 다시 꺼내지 않는다
        timeDealCache.removeTimedOut(TimeDealQueueKey.START, ids);
    }

    @Scheduled(fixedDelay = 1000)
    public void endScheduler() {
        List<String> ids = timeDealCache.getTimeDealIds(TimeDealQueueKey.END);
        if (ids.isEmpty()) {
            return;
        }
        timeDealService.endTimeDeals(ids);
        timeDealCache.removeTimedOut(TimeDealQueueKey.END, ids);
    }

    /** Redis 예약이 사라졌거나 저장에 실패한 타임딜을 DB 기준으로 찾아 시작·종료한다. */
    @Scheduled(fixedDelay = 30_000)
    public void recoverMissedTimeDeals() {
        Instant now = Instant.now();
        List<String> toStart = timeDealRepository.findIdsToStart(now).stream().map(UUID::toString).toList();
        if (!toStart.isEmpty()) {
            timeDealService.startTimeDeals(toStart);
        }
        List<String> toEnd = timeDealRepository.findIdsToEnd(now).stream().map(UUID::toString).toList();
        if (!toEnd.isEmpty()) {
            timeDealService.endTimeDeals(toEnd);
        }
    }
}

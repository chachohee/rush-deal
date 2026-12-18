package com.rushcrew.queue.application.command.policy;

import com.rushcrew.queue.domain.entity.QueuePolicy;
import com.rushcrew.queue.domain.enums.QueuePolicyStatus;
import com.rushcrew.queue.domain.vo.TimePeriod;
import com.rushcrew.queue.domain.vo.TrafficSetting;
import java.time.LocalDateTime;
import lombok.Builder;

/** 바꿀 값만 채운다. null인 값은 기존 값을 그대로 쓴다. */
@Builder
public record UpdatePolicyCommand(
    String timeDealName,
    QueuePolicyStatus status,
    LocalDateTime startTime,
    LocalDateTime endTime,
    Integer maxCapacity,
    Integer limitSize,
    Integer queueGap,
    Integer ttl
) {

    public void applyTo(QueuePolicy policy) {
        TimePeriod period = policy.getTimePeriod();
        TrafficSetting traffic = policy.getTrafficSetting();
        policy.update(
            orElse(timeDealName, policy.getTimeDealName()),
            orElse(status, policy.getStatus()),
            new TimePeriod(
                orElse(startTime, period.getStartTime()),
                orElse(endTime, period.getEndTime())),
            new TrafficSetting(
                orElse(maxCapacity, traffic.getMaxCapacity()),
                orElse(limitSize, traffic.getLimitSize()),
                orElse(queueGap, traffic.getQueueGap()),
                orElse(ttl, traffic.getTtl()))
        );
    }

    private static <T> T orElse(T value, T current) {
        return value != null ? value : current;
    }
}

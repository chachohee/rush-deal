package com.rushcrew.queue.presentation.dto.request;

import com.rushcrew.queue.application.command.policy.UpdatePolicyCommand;
import com.rushcrew.queue.domain.enums.QueuePolicyStatus;
import java.time.LocalDateTime;
import java.util.UUID;

public record UpdatePolicyRequest(
    UUID productId,
    String timeDealName,
    QueuePolicyStatus status,
    LocalDateTime startTime,
    LocalDateTime endTime,
    Integer maxCapacity,
    Integer limitSize,
    Integer queueGap,
    Integer ttl
) {
    public UpdatePolicyCommand toCommand() {
        return UpdatePolicyCommand.builder()
            .timeDealName(timeDealName)
            .status(status)
            .startTime(startTime)
            .endTime(endTime)
            .maxCapacity(maxCapacity)
            .limitSize(limitSize)
            .queueGap(queueGap)
            .ttl(ttl)
            .build();
    }
}

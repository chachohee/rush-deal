package com.rushcrew.queue.domain.vo;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.queue.common.QueueErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TrafficSetting {

    // 전체 시스템에서 수용 가능한 최대 활성 인원 (Max Capacity)
    @Column(name = "max_capacity", nullable = false)
    private Integer maxCapacity;

    // 변경 회당 활성 허용 인원 (한 번 스케줄링 돌 때 진입시킬 인원 : Batch 사이즈)
    @Column(name = "limit_size", nullable = false)
    private Integer limitSize;

    // 활성 체크 주기 (몇 초 마다 확인해서 들여보낼 지 주기)
    @Column(name = "queue_gap", nullable = false)
    private Integer queueGap;

    // 토큰 유효 시 (Active 토큰의 만료 시간 (예: 300초))
    @Column(name = "ttl", nullable = false)
    private Integer ttl;

    public TrafficSetting(Integer maxCapacity, Integer limitSize, Integer queueGap, Integer ttl) {
        if (maxCapacity == null || maxCapacity <= 0) {
            throw new BusinessException(QueueErrorCode.INVALID_MAX_CAPACITY);
        }

        if (limitSize == null || limitSize <= 0) {
            throw new BusinessException(QueueErrorCode.INVALID_LIMIT_SIZE);
        }

        if (maxCapacity < limitSize) {
            throw new BusinessException(QueueErrorCode.LIMIT_SIZE_EXCEEDS_CAPACITY);
        }

        if (queueGap == null || queueGap <= 0) {
            throw new BusinessException(QueueErrorCode.INVALID_QUEUE_GAP);
        }

        if (ttl == null || ttl < 60) {
            throw new BusinessException(QueueErrorCode.INVALID_TTL);
        }
        this.maxCapacity = maxCapacity;
        this.limitSize = limitSize;
        this.queueGap = queueGap;
        this.ttl = ttl;
    }
}

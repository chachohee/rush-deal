package com.rushcrew.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.queue.application.command.policy.CreatePolicyCommand;
import com.rushcrew.queue.application.command.policy.UpdatePolicyCommand;
import com.rushcrew.queue.application.command.queue.EnterQueueCommand;
import com.rushcrew.queue.application.dto.QueueRedisResponse;
import com.rushcrew.queue.application.service.QueuePolicyService;
import com.rushcrew.queue.application.service.QueueService;
import com.rushcrew.queue.domain.enums.QueuePolicyStatus;
import com.rushcrew.queue.domain.enums.QueueStatus;
import com.rushcrew.queue.domain.repository.QueueRepository;
import com.rushcrew.queue.domain.vo.TimePeriod;
import com.rushcrew.queue.domain.vo.TrafficSetting;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

class QueueServiceIntegrationTest extends IntegrationTestBase {

    @Autowired QueueService queueService;
    @Autowired QueuePolicyService policyService;
    @Autowired QueueRepository queueRepository;
    @Autowired KafkaTemplate<String, Object> kafkaTemplate;

    private final TrafficSetting traffic = new TrafficSetting(2, 1, 3600, 300);
    private UUID productId;

    @BeforeEach
    void setUp() {
        productId = UUID.randomUUID();
    }

    private UUID openPolicy(QueuePolicyStatus status, LocalDateTime start) {
        return policyService.createQueuePolicy(new CreatePolicyCommand(
            productId, "딜", status, new TimePeriod(start, start.plusHours(3)), traffic), 1L).policyId();
    }

    private UUID openPolicy() {
        return openPolicy(QueuePolicyStatus.RUNNING, LocalDateTime.now().minusHours(1));
    }

    private QueueRedisResponse enter(long userId) {
        return queueService.enterQueue(EnterQueueCommand.of(productId, userId, "USER"));
    }

    @Test
    @DisplayName("동시에 들어와도 최대 인원까지만 바로 입장한다")
    void enter_neverExceedsCapacity() throws Exception {
        openPolicy();
        List<Callable<QueueStatus>> tasks = new ArrayList<>();
        for (long user = 1; user <= 30; user++) {
            long userId = user;
            tasks.add(() -> enter(userId).status());
        }
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var result : pool.invokeAll(tasks)) {
                result.get();
            }
        }
        assertThat(queueRepository.countActiveTokens(productId)).isEqualTo(2);
    }

    @Test
    @DisplayName("자리가 나도 먼저 기다린 사람이 있으면 새로 온 사람은 뒤에 선다")
    void enter_doesNotOvertakeWaitingUsers() throws Exception {
        openPolicy();
        QueueRedisResponse first = enter(1);
        enter(2);
        QueueRedisResponse third = enter(3);
        Thread.sleep(5);
        assertThat(third.status()).isEqualTo(QueueStatus.WAITING);
        assertThat(third.rank()).isEqualTo(1);
        assertThat(Duration.between(third.enteredAt(), LocalDateTime.now()).abs()).isLessThan(Duration.ofMinutes(1));

        queueService.exitQueue(productId, first.token().toString(), 1L);
        QueueRedisResponse fourth = enter(4);
        assertThat(fourth.status()).isEqualTo(QueueStatus.WAITING);
        assertThat(fourth.rank()).isEqualTo(2);

        queueService.activateTokens(productId, traffic);
        assertThat(queueService.getQueueRank(productId, third.token().toString(), 3L).status())
            .isEqualTo(QueueStatus.ACTIVE);
    }

    @Test
    @DisplayName("시작 전이거나 일시 중지 상태면 자리가 있어도 대기한다")
    void enter_waitsWhenNotRunning() {
        openPolicy(QueuePolicyStatus.RUNNING, LocalDateTime.now().plusHours(1));
        assertThat(enter(1).status()).isEqualTo(QueueStatus.WAITING);

        productId = UUID.randomUUID();
        openPolicy(QueuePolicyStatus.PAUSED, LocalDateTime.now().minusHours(1));
        assertThat(enter(1).status()).isEqualTo(QueueStatus.WAITING);
    }

    @Test
    @DisplayName("입장한 본인의 토큰만 주문에 쓸 수 있고, 남의 토큰은 지울 수 없다")
    void token_belongsToOwner() {
        openPolicy();
        String token = enter(1).token().toString();

        assertThat(queueService.validateActivatedQueueToken(productId, token, 2L, "USER")).isFalse();
        queueService.exitQueue(productId, token, 2L);
        assertThat(queueService.validateActivatedQueueToken(productId, token, 1L, "USER")).isTrue();

        queueService.exitQueue(productId, token, 1L);
        assertThat(queueService.validateActivatedQueueToken(productId, token, 1L, "USER")).isFalse();
    }

    @Test
    @DisplayName("품절되면 들어올 수 없고, 취소로 재고가 생기면 다시 들어올 수 있다")
    void soldOut_thenAvailable() {
        openPolicy();
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            kafkaTemplate.send("product-sold-out", productId.toString(),
                Map.of("timeDealId", UUID.randomUUID(), "productId", productId, "status", "SOLDOUT"));
            assertThat(queueRepository.isSoldOut(productId)).isTrue();
        });
        assertThatThrownBy(() -> enter(1)).isInstanceOf(BusinessException.class);

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            kafkaTemplate.send("product-sold-out", productId.toString(),
                Map.of("timeDealId", UUID.randomUUID(), "productId", productId, "status", "AVAILABLE"));
            assertThat(queueRepository.isSoldOut(productId)).isFalse();
        });
        assertThat(enter(1).status()).isEqualTo(QueueStatus.ACTIVE);
    }

    @Test
    @DisplayName("정책 수정은 보낸 값만 바꾼다")
    void updatePolicy_keepsOtherValues() {
        UUID policyId = openPolicy();
        var updated = policyService.updateQueuePolicy(
            UpdatePolicyCommand.builder().status(QueuePolicyStatus.PAUSED).build(), policyId, 1L);

        assertThat(updated.status()).isEqualTo(QueuePolicyStatus.PAUSED);
        assertThat(updated.timeDealName()).isEqualTo("딜");
        assertThat(updated.limitSize()).isEqualTo(1);
    }
}

package com.rushcrew.timedeal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.timedeal.application.command.ConfirmStockCommand;
import com.rushcrew.timedeal.application.command.CreateStockCommand;
import com.rushcrew.timedeal.application.command.CreateTimeDealCommand;
import com.rushcrew.timedeal.application.command.ReserveStockCommand;
import com.rushcrew.timedeal.application.command.RestoreStockCommand;
import com.rushcrew.timedeal.application.command.UpdateTimeDealCommand;
import com.rushcrew.timedeal.application.model.ProductInfo;
import com.rushcrew.timedeal.application.port.out.event.StockReservedEvent;
import com.rushcrew.timedeal.application.port.out.event.StockSoldOutEvent;
import com.rushcrew.timedeal.application.result.TimeDealProductResult;
import com.rushcrew.timedeal.application.service.StockService;
import com.rushcrew.timedeal.application.service.TimeDealService;
import com.rushcrew.timedeal.domain.port.ProductClient;
import com.rushcrew.timedeal.domain.vo.EventType;
import com.rushcrew.timedeal.domain.vo.LimitQuantity;
import com.rushcrew.timedeal.domain.vo.OrderId;
import com.rushcrew.timedeal.domain.vo.Period;
import com.rushcrew.timedeal.domain.vo.Price;
import com.rushcrew.timedeal.domain.vo.Quantity;
import com.rushcrew.timedeal.domain.vo.TimeDealStatus;
import com.rushcrew.timedeal.infrastructure.kafka.publisher.StockEventProducer;
import com.rushcrew.timedeal.infrastructure.scheduler.TimeDealScheduler;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 재고 예약·확정·복구를 실제 DB로 확인한다. 상품 서비스와 Kafka 발행만 흉내 낸다. */
class StockFlowIntegrationTest extends IntegrationTestBase {

    private static final Long SELLER = 5L;

    @Autowired StockService stockService;
    @Autowired TimeDealService timeDealService;
    @Autowired TimeDealScheduler scheduler;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;

    @MockitoBean ProductClient productClient;
    @MockitoBean StockEventProducer stockEventProducer;

    private UUID productId;
    private UUID timeDealId;
    private List<UUID> stockIds;

    @BeforeEach
    void setUp() {
        productId = UUID.randomUUID();
        when(productClient.getProductItemIds(any())).thenReturn(
            ProductInfo.of(List.of(UUID.randomUUID(), UUID.randomUUID()), SELLER, 10000L, null));
        timeDealId = openTimeDeal();
        stockIds = addStocks(timeDealId, 5L);
    }

    private UUID openTimeDeal() {
        Instant now = Instant.now();
        UUID id = timeDealService.createTimeDeal(SELLER, "SELLER", new CreateTimeDealCommand(
            "신발 타임딜", "설명", Price.of(8000L), LimitQuantity.of(null),
            Period.of(now.plusSeconds(3600), now.plusSeconds(7200)), TimeDealStatus.ENDED, productId
        )).timeDealId();
        jdbc.update("UPDATE time_deal_schema.p_time_deal SET status = 'IN_PROGRESS' WHERE id = ?", id);
        return id;
    }

    private List<UUID> addStocks(UUID dealId, long count) {
        timeDealService.getTimeDealDetail(dealId).timeDealProdutResultList()
            .forEach(p -> stockService.createStock(new CreateStockCommand(p.id(), count)));
        return timeDealService.getTimeDealDetail(dealId).timeDealProdutResultList().stream()
            .map(TimeDealProductResult::stockId).toList();
    }

    private void reserve(UUID orderId, UUID stockId, long quantity) {
        stockService.reserveStocksBatch(timeDealId, productId, List.of(new ReserveStockCommand(
            OrderId.of(orderId), UUID.randomUUID(), stockId, Quantity.positive(quantity), 1L)));
    }

    private void confirm(UUID orderId, UUID stockId, long quantity) {
        stockService.confirmStocksBatch(List.of(
            new ConfirmStockCommand(OrderId.of(orderId), stockId, Quantity.positive(quantity))));
    }

    private void restore(UUID orderId, UUID stockId, long quantity) {
        stockService.restoreStocksBatch(List.of(new RestoreStockCommand(
            UUID.randomUUID(), stockId, Quantity.positive(quantity), OrderId.of(orderId), "취소")));
    }

    private void assertCounts(UUID stockId, long available, long reserved, long sold) {
        var stock = stockService.getStock(1L, "MASTER", stockId);
        assertThat(List.of(stock.availableStock(), stock.reservedStock(), stock.soldStock()))
            .containsExactly(available, reserved, sold);
    }

    private TimeDealStatus dealStatus() {
        return timeDealService.getTimeDealForOrder(timeDealId).getStatus();
    }

    @Test
    @DisplayName("새 타임딜은 요청에 적힌 상태와 상관없이 SCHEDULED로 만들어진다")
    void create_alwaysScheduled() {
        Instant now = Instant.now();
        UUID id = timeDealService.createTimeDeal(SELLER, "SELLER", new CreateTimeDealCommand(
            "t", "d", Price.of(1L), LimitQuantity.of(1L),
            Period.of(now.plusSeconds(60), now.plusSeconds(90)), TimeDealStatus.IN_PROGRESS, productId)).timeDealId();
        assertThat(timeDealService.getTimeDealForOrder(id).getStatus()).isEqualTo(TimeDealStatus.SCHEDULED);
    }

    @Test
    @DisplayName("예약 → 확정 → 환불 순서로 수량이 바뀌고, 같은 요청이 다시 와도 한 번만 반영된다")
    void reserveConfirmRestore_areIdempotent() {
        UUID stockId = stockIds.get(0);
        UUID orderId = UUID.randomUUID();

        reserve(orderId, stockId, 2);
        reserve(orderId, stockId, 2);
        assertCounts(stockId, 3, 2, 0);
        Mockito.verify(stockEventProducer, Mockito.times(2)).publishStockReserved(any(StockReservedEvent.class));
        assertThat(redis.opsForValue().get("tds:" + stockId)).isEqualTo("3");

        confirm(orderId, stockId, 2);
        confirm(orderId, stockId, 2);
        assertCounts(stockId, 3, 0, 2);

        restore(orderId, stockId, 2);
        restore(orderId, stockId, 2);
        assertCounts(stockId, 5, 0, 0);
        assertThat(redis.opsForValue().get("tds:" + stockId)).isEqualTo("5");
    }

    @Test
    @DisplayName("확정보다 환불이 먼저 도착해도 재고가 맞는다")
    void restoreBeforeConfirm() {
        UUID stockId = stockIds.get(0);
        UUID orderId = UUID.randomUUID();
        reserve(orderId, stockId, 1);

        restore(orderId, stockId, 1);
        confirm(orderId, stockId, 1);
        assertCounts(stockId, 5, 0, 0);

        restore(UUID.randomUUID(), stockId, 1); // 예약한 적 없는 주문
        assertCounts(stockId, 5, 0, 0);
    }

    @Test
    @DisplayName("동시에 주문해도 재고보다 많이 팔리지 않고, 모든 옵션이 나갔을 때만 타임딜이 품절된다")
    void concurrentReserve_neverOversells() throws Exception {
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            UUID stockId = stockIds.get(i % 2);
            tasks.add(() -> {
                try {
                    reserve(UUID.randomUUID(), stockId, 1);
                    return true;
                } catch (BusinessException e) {
                    return false;
                }
            });
        }
        int success = 0;
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (var result : pool.invokeAll(tasks)) {
                success += result.get() ? 1 : 0;
            }
        }
        assertThat(success).isEqualTo(10);
        stockIds.forEach(id -> assertCounts(id, 0, 5, 0));
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.SOLD_OUT);
    }

    @Test
    @DisplayName("한 옵션만 품절이면 계속 판매하고, 품절 뒤 취소가 나오면 다시 판매한다")
    void saleStatus_followsAllOptions() {
        UUID orderId = UUID.randomUUID();
        reserve(orderId, stockIds.get(0), 5);
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.IN_PROGRESS);

        reserve(UUID.randomUUID(), stockIds.get(1), 5);
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.SOLD_OUT);

        restore(orderId, stockIds.get(0), 5);
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.IN_PROGRESS);

        ArgumentCaptor<StockSoldOutEvent> events = ArgumentCaptor.forClass(StockSoldOutEvent.class);
        Mockito.verify(stockEventProducer, Mockito.times(2)).publishStockSoldOut(events.capture());
        assertThat(events.getAllValues()).extracting(StockSoldOutEvent::status)
            .containsExactly("SOLDOUT", "AVAILABLE");
        assertThat(events.getAllValues()).extracting(StockSoldOutEvent::productId).containsOnly(productId);
    }

    @Test
    @DisplayName("다른 상품이나 다른 타임딜의 재고로 주문할 수 없고, 종료된 타임딜도 예약할 수 없다")
    void reserve_rejectsMismatchAndEnded() {
        ReserveStockCommand command = new ReserveStockCommand(
            OrderId.of(UUID.randomUUID()), UUID.randomUUID(), stockIds.get(0), Quantity.positive(1L), 1L);

        assertThatThrownBy(() -> stockService.reserveStocksBatch(
            timeDealId, UUID.randomUUID(), List.of(command))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> stockService.reserveStocksBatch(
            UUID.randomUUID(), productId, List.of(command))).isInstanceOf(BusinessException.class);

        timeDealService.forceEndTimeDeal(timeDealId);
        assertThatThrownBy(() -> stockService.reserveStocksBatch(
            timeDealId, productId, List.of(command))).isInstanceOf(BusinessException.class);
        assertCounts(stockIds.get(0), 5, 0, 0);
    }

    @Test
    @DisplayName("다른 판매자의 타임딜은 수정할 수 없고, 내 목록에는 내 타임딜만 나온다")
    void seller_canOnlyTouchOwnDeals() {
        UpdateTimeDealCommand update = new UpdateTimeDealCommand("바뀐 제목", null, null, null, null, null);

        assertThatThrownBy(() -> timeDealService.updateTimeDeal(999L, "SELLER", timeDealId, update))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> stockService.getStock(999L, "SELLER", stockIds.get(0)))
            .isInstanceOf(BusinessException.class);

        timeDealService.updateTimeDeal(SELLER, "SELLER", timeDealId, update);
        assertThat(timeDealService.getTimeDealForOrder(timeDealId).getTitle()).isEqualTo("바뀐 제목");

        assertThat(timeDealService.getSellerTimeDeals(999L, null, PageRequest.of(0, 10))).isEmpty();
        assertThat(timeDealService.getSellerTimeDeals(SELLER, null, PageRequest.of(0, 100)))
            .anyMatch(deal -> deal.id().equals(timeDealId));
    }

    @Test
    @DisplayName("Redis 예약이 사라진 타임딜도 DB를 보고 시작하고 종료한다")
    void scheduler_recoversWithoutRedis() {
        jdbc.update("UPDATE time_deal_schema.p_time_deal SET status = 'SCHEDULED', start_at = ? WHERE id = ?",
            java.sql.Timestamp.from(Instant.now().minusSeconds(86_400)), timeDealId);
        scheduler.recoverMissedTimeDeals();
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.IN_PROGRESS);

        jdbc.update("UPDATE time_deal_schema.p_time_deal SET end_at = ? WHERE id = ?",
            java.sql.Timestamp.from(Instant.now().minusSeconds(80_000)), timeDealId);
        scheduler.recoverMissedTimeDeals();
        assertThat(dealStatus()).isEqualTo(TimeDealStatus.ENDED);
    }

    @Test
    @DisplayName("재고 이력을 종류별로 조회할 수 있고, 다 팔린 재고도 지울 수 있다")
    void logsAndDelete() {
        UUID stockId = stockIds.get(0);
        UUID orderId = UUID.randomUUID();
        reserve(orderId, stockId, 5);
        confirm(orderId, stockId, 5);

        assertThat(stockService.getStockLogs(stockId, EventType.SELL, PageRequest.of(0, 10))).hasSize(1);
        stockService.deleteStock(stockId, 1L);
        restore(orderId, stockId, 5);
        assertThat(timeDealService.getTimeDealDetail(timeDealId).timeDealProdutResultList())
            .filteredOn(p -> p.stockId() == null).hasSize(1);
    }
}

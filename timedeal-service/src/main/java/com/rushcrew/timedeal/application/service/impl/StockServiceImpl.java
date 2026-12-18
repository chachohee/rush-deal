package com.rushcrew.timedeal.application.service.impl;

import com.rushcrew.common.enums.UserRole;
import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.common.global.error.CommonErrorCode;
import com.rushcrew.timedeal.application.command.ConfirmStockCommand;
import com.rushcrew.timedeal.application.command.CreateStockCommand;
import com.rushcrew.timedeal.application.command.ReserveStockCommand;
import com.rushcrew.timedeal.application.command.RestoreStockCommand;
import com.rushcrew.timedeal.application.command.UpdateStockCountCommand;
import com.rushcrew.timedeal.application.event.StockChangedEvent;
import com.rushcrew.timedeal.application.event.StockCreatedEvent;
import com.rushcrew.timedeal.application.event.StockDeletedEvent;
import com.rushcrew.timedeal.application.event.StockRestoredEvent;
import com.rushcrew.timedeal.application.event.TimeDealUpdatedEvent;
import com.rushcrew.timedeal.application.port.out.event.StockReservedEvent;
import com.rushcrew.timedeal.application.port.out.event.StockSoldOutEvent;
import com.rushcrew.timedeal.application.result.CreateStockResult;
import com.rushcrew.timedeal.application.result.StockLogResult;
import com.rushcrew.timedeal.application.result.StockResult;
import com.rushcrew.timedeal.application.result.UpdateStockCountResult;
import com.rushcrew.timedeal.application.model.ProductInfo;
import com.rushcrew.timedeal.application.service.StockPolicy;
import com.rushcrew.timedeal.application.service.StockService;
import com.rushcrew.timedeal.domain.entity.StockLog;
import com.rushcrew.timedeal.domain.entity.TimeDeal;
import com.rushcrew.timedeal.domain.entity.TimeDealProduct;
import com.rushcrew.timedeal.domain.entity.TimeDealStock;
import com.rushcrew.timedeal.domain.exception.TimeDealErrorCode;
import com.rushcrew.timedeal.domain.port.ProductClient;
import com.rushcrew.timedeal.domain.repository.StockRepository;
import com.rushcrew.timedeal.domain.repository.TimeDealRepository;
import com.rushcrew.timedeal.domain.vo.EventType;
import com.rushcrew.timedeal.domain.vo.TimeDealStatus;
import com.rushcrew.timedeal.domain.vo.TimeDealStockStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.UUID;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class StockServiceImpl implements StockService {

	private final TimeDealRepository timeDealRepository;
	private final StockRepository stockRepository;
	private final ApplicationEventPublisher eventPublisher;
	private final ProductClient productClient;

	private final StockPolicy stockPolicy;

	@Override
	@Transactional
	public CreateStockResult createStock(CreateStockCommand command) {
		TimeDealProduct timeDealProduct =
			timeDealRepository.findProductByProductId(command.productId())
				.orElseThrow(() -> new BusinessException(TimeDealErrorCode.NOT_FOUND_PRODUCT));

		// command.productId() 는 TimeDealProduct.id 이므로 실제 Product.id 는 itemIds 에서 추출
		ProductInfo productInfo = productClient.getProductItemIds(
			timeDealProduct.getItemIds().getProductId());
		BigDecimal originalPrice = BigDecimal.valueOf(productInfo.price().getAmount());

		timeDealRepository.lockByIds(List.of(timeDealProduct.getTimeDeal().getId()));
		TimeDealStock newStock = TimeDealStock.create(command, timeDealProduct, originalPrice);
		stockRepository.save(newStock);
		syncSaleStatus(newStock.getTimeDealProduct().getTimeDeal());

		eventPublisher.publishEvent(new StockCreatedEvent(newStock.getId(), command.totalStock()));

		return CreateStockResult.of(newStock, command.totalStock());
	}

	@Override
	@Transactional
	public UpdateStockCountResult changeStockCount(UUID stockId, UpdateStockCountCommand command) {
		timeDealRepository.lockByStockIds(List.of(stockId));
		TimeDealStock stock = stockPolicy.getStockOrThrow(stockId);
		Long previousStock = stock.getStockCounts().getAvailable();

		Long quantity = command.quantity().getQuantity();
		stock.validQuantity(quantity);

		stock.changeAvailable(quantity, command.reason());
		syncSaleStatus(stock.getTimeDealProduct().getTimeDeal());

		eventPublisher.publishEvent(new StockChangedEvent(stockId, quantity));

		return UpdateStockCountResult.of(
			stock.getId(), stock.getTimeDealProduct().getId(),
			previousStock, stock.getStockCounts().getAvailable(), quantity
		);
	}

	@Override
	@Transactional(readOnly = true)
	public Page<StockResult> getStocks(
		String keyword, UUID productId, TimeDealStockStatus status, Pageable pageable
	) {
		String pattern = (keyword == null || keyword.isBlank()) ? null : "%" + keyword + "%";
		return stockRepository.findStockResults(pattern, productId, status, pageable);
	}

	@Override
	@Transactional(readOnly = true)
	public List<StockResult> getLowStock(Long sellerId, Long threshold, int limit) {
		return stockRepository.findLowStockBySellerId(sellerId, threshold, limit);
	}

	@Override
	@Transactional(readOnly = true)
	public StockResult getStock(Long userId, String role, UUID stockId) {
		StockResult result = stockRepository.findStockResultById(stockId)
			.orElseThrow(() -> new BusinessException(TimeDealErrorCode.NOT_FOUND_STOCK));

		if (UserRole.SELLER.name().equals(role) && !Objects.equals(userId, result.sellerId())) {
			throw new BusinessException(CommonErrorCode.FORBIDDEN);
		}
		return result;
	}

	@Override
	@Transactional
	public void deleteStock(UUID stockId, Long userId) {
		timeDealRepository.lockByStockIds(List.of(stockId));
		TimeDealStock stock = stockPolicy.getStockOrThrow(stockId);

		stock.delete(userId);
		syncSaleStatus(stock.getTimeDealProduct().getTimeDeal());
		eventPublisher.publishEvent(new StockDeletedEvent(stockId));
	}

	@Override
	@Transactional(readOnly = true)
	public Page<StockLogResult> getStockLogs(UUID stockId, EventType eventType, Pageable pageable) {
		return stockRepository.findLogByIdAndFilter(stockId, eventType, pageable);
	}
	@Override
	@Transactional
	public void reserveStocksBatch(UUID timeDealId, UUID productId, List<ReserveStockCommand> commands) {
		if (commands.isEmpty()) {
			throw new BusinessException(TimeDealErrorCode.INVALID_ORDER_INFO);
		}
		UUID sagaId = commands.get(0).sagaId();
		UUID orderId = commands.get(0).orderId().getOrderId();

		Map<UUID, TimeDealStock> stocks = lockStocks(
			commands.stream().map(ReserveStockCommand::stockId).toList());

		// 같은 메시지가 다시 온 경우: 재고를 또 빼지 않는다
		Map<UUID, EventType> lastEvents = new HashMap<>();
		commands.forEach(c -> stockRepository.findLastByStockIdAndOrderId(c.stockId(), orderId)
			.ifPresent(stockLog -> lastEvents.put(c.stockId(), stockLog.getEventType())));
		if (!lastEvents.isEmpty()) {
			log.info("[Saga-{}] 이미 처리한 재고 예약 요청: orderId={}, 상태={}", sagaId, orderId, lastEvents.values());
			if (lastEvents.values().stream().allMatch(type -> type == EventType.RESERVE)) {
				publishReserved(sagaId, timeDealId, commands, stocks);
			}
			return;
		}

		validateReservable(timeDealId, productId, commands, stocks);

		for (ReserveStockCommand command : commands) {
			stocks.get(command.stockId()).reserve(command.quantity(), command.orderId());
			eventPublisher.publishEvent(new com.rushcrew.timedeal.application.event.StockReservedEvent(
				command.stockId(), command.quantity().getQuantity()));
		}
		syncSaleStatus(stocks.values());
		publishReserved(sagaId, timeDealId, commands, stocks);
		log.info("[Saga-{}] 재고 예약 완료: orderId={}, itemCount={}", sagaId, orderId, commands.size());
	}

	@Override
	@Transactional
	public void confirmStocksBatch(List<ConfirmStockCommand> commands) {
		Map<UUID, TimeDealStock> stocks = lockStocks(
			commands.stream().map(ConfirmStockCommand::stockId).toList());

		for (ConfirmStockCommand command : commands) {
			UUID orderId = command.orderId().getOrderId();
			StockLog lastLog = stockRepository.findLastByStockIdAndOrderId(command.stockId(), orderId).orElse(null);

			// 이미 확정했거나, 확정 전에 환불되어 예약을 푼 주문이면 바꿀 것이 없다
			if (lastLog == null || lastLog.getEventType() != EventType.RESERVE) {
				log.info("재고 확정 건너뜀: orderId={}, stockId={}, 상태={}",
					orderId, command.stockId(), lastLog == null ? "예약 없음" : lastLog.getEventType());
				continue;
			}
			lastLog.validateOrderQuantity(command.quantity());
			stocks.get(command.stockId()).confirm(command.orderId(), command.quantity());
		}
	}

	@Override
	@Transactional
	public void restoreStocksBatch(List<RestoreStockCommand> commands) {
		Map<UUID, TimeDealStock> stocks = lockStocks(
			commands.stream().map(RestoreStockCommand::stockId).toList());

		for (RestoreStockCommand command : commands) {
			UUID orderId = command.orderId().getOrderId();
			StockLog lastLog = stockRepository.findLastByStockIdAndOrderId(command.stockId(), orderId).orElse(null);

			// 예약한 적이 없거나 이미 되돌린 주문이면 바꿀 것이 없다
			if (lastLog == null
				|| (lastLog.getEventType() != EventType.RESERVE && lastLog.getEventType() != EventType.SELL)) {
				log.info("재고 복구 건너뜀: orderId={}, stockId={}, 상태={}",
					orderId, command.stockId(), lastLog == null ? "예약 없음" : lastLog.getEventType());
				continue;
			}
			lastLog.validateOrderQuantity(command.quantity());
			lastLog.getEventType().applyRestore(
				stocks.get(command.stockId()), command.orderId(), command.quantity(), command.reason());
			eventPublisher.publishEvent(
				new StockRestoredEvent(command.stockId(), command.quantity().getQuantity()));
		}
		syncSaleStatus(stocks.values());
	}

	private Map<UUID, TimeDealStock> lockStocks(List<UUID> stockIds) {
		timeDealRepository.lockByStockIds(stockIds);
		Map<UUID, TimeDealStock> stocks = stockRepository.findStocksForReservation(stockIds).stream()
			.collect(Collectors.toMap(TimeDealStock::getId, Function.identity()));
		if (stocks.size() != stockIds.size()) {
			throw new BusinessException(TimeDealErrorCode.NOT_FOUND_STOCK);
		}
		return stocks;
	}

	/** 주문에 적힌 타임딜·상품의 재고가 맞는지, 지금 팔고 있는지, 수량이 충분한지 확인한다. */
	private void validateReservable(
		UUID timeDealId, UUID productId, List<ReserveStockCommand> commands, Map<UUID, TimeDealStock> stocks
	) {
		for (ReserveStockCommand command : commands) {
			TimeDealStock stock = stocks.get(command.stockId());
			TimeDealProduct product = stock.getTimeDealProduct();

			if (stock.isDeleted()) {
				throw new BusinessException(TimeDealErrorCode.NOT_FOUND_STOCK);
			}
			if (!stock.getTimeDealId().equals(timeDealId)
				|| !product.getItemIds().getProductId().equals(productId)) {
				throw new BusinessException(TimeDealErrorCode.INVALID_ORDER_INFO);
			}
			if (stock.getStockCounts().getAvailable() < command.quantity().getQuantity()) {
				throw new BusinessException(TimeDealErrorCode.OUT_OF_STOCK);
			}
			if (product.getTimeDeal().getStatus() != TimeDealStatus.IN_PROGRESS) {
				throw new BusinessException(TimeDealErrorCode.TIME_DEAL_NOT_IN_PROGRESS);
			}
		}
	}

	private void publishReserved(
		UUID sagaId, UUID timeDealId, List<ReserveStockCommand> commands, Map<UUID, TimeDealStock> stocks
	) {
		List<StockReservedEvent.ReservedStockItem> items = commands.stream().map(command -> {
			TimeDealStock stock = stocks.get(command.stockId());
			TimeDealProduct product = stock.getTimeDealProduct();
			TimeDeal timeDeal = product.getTimeDeal();
			return new StockReservedEvent.ReservedStockItem(
				stock.getId().toString(),
				product.getItemIds().getProductId().toString(),
				product.getItemIds().getOptionId().toString(),
				command.quantity().getQuantity(),
				BigDecimal.valueOf(timeDeal.getPrice().getAmount()),
				stock.getOriginalPrice(),
				timeDeal.getTimeDealInfo().getTitle(),
				timeDeal.getTimeDealInfo().getSellerId()
			);
		}).toList();
		eventPublisher.publishEvent(StockReservedEvent.of(sagaId.toString(), timeDealId.toString(), items));
	}

	private void syncSaleStatus(Collection<TimeDealStock> stocks) {
		stocks.stream().map(stock -> stock.getTimeDealProduct().getTimeDeal()).distinct()
			.forEach(this::syncSaleStatus);
	}

	/** 옵션 재고에 맞춰 타임딜의 품절 상태를 바꾸고, 바뀌었으면 대기열·알림·검색에 알린다. */
	private void syncSaleStatus(TimeDeal timeDeal) {
		if (!timeDeal.syncSaleStatus()) {
			return;
		}
		boolean soldOut = timeDeal.getStatus() == TimeDealStatus.SOLD_OUT;
		eventPublisher.publishEvent(new StockSoldOutEvent(
			timeDeal.getId(),
			timeDeal.getTimeDealProducts().get(0).getItemIds().getProductId(),
			soldOut ? StockSoldOutEvent.SOLD_OUT : StockSoldOutEvent.AVAILABLE,
			LocalDateTime.now()
		));
		eventPublisher.publishEvent(new TimeDealUpdatedEvent(timeDeal.getId()));
	}
}

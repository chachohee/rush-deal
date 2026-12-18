package com.rushcrew.timedeal.application.service;

import com.rushcrew.timedeal.application.command.ConfirmStockCommand;
import com.rushcrew.timedeal.application.command.CreateStockCommand;
import com.rushcrew.timedeal.application.command.ReserveStockCommand;
import com.rushcrew.timedeal.application.command.RestoreStockCommand;
import com.rushcrew.timedeal.application.command.UpdateStockCountCommand;
import com.rushcrew.timedeal.application.result.CreateStockResult;
import com.rushcrew.timedeal.application.result.StockLogResult;
import com.rushcrew.timedeal.application.result.StockResult;
import com.rushcrew.timedeal.application.result.UpdateStockCountResult;
import com.rushcrew.timedeal.domain.vo.EventType;
import com.rushcrew.timedeal.domain.vo.TimeDealStockStatus;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface StockService {

    CreateStockResult createStock(CreateStockCommand command);

    UpdateStockCountResult changeStockCount(UUID stockId, UpdateStockCountCommand command);

    void deleteStock(UUID stockId, Long userId);

    Page<StockResult> getStocks(
        String keyword, UUID productId, TimeDealStockStatus status, Pageable pageable);

    List<StockResult> getLowStock(Long sellerId, Long threshold, int limit);

    StockResult getStock(Long userId, String role, UUID stockId);




    Page<StockLogResult> getStockLogs(UUID stockId, EventType eventType, Pageable pageable);

	/**
	 * 주문 한 건의 재고를 모두 예약하거나, 하나라도 안 되면 모두 예약하지 않는다.
	 * 같은 주문이 다시 들어오면 재고는 그대로 두고 예약 완료 이벤트만 다시 보낸다.
	 */
	void reserveStocksBatch(UUID timeDealId, UUID productId, List<ReserveStockCommand> commands);

	/** 결제가 끝난 주문의 예약 재고를 판매 재고로 바꾼다. 이미 처리했거나 취소된 주문은 건너뛴다. */
	void confirmStocksBatch(List<ConfirmStockCommand> commands);

	void restoreStocksBatch(List<RestoreStockCommand> commands);
}

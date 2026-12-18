package com.rushcrew.order_service.infrastructure.batch.job;

import java.time.Instant;
import java.util.UUID;

import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.item.support.ListItemReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.rushcrew.order_service.application.command.service.ConfirmPurchaseService;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 결제 후 7일이 지난 주문을 자동으로 구매확정한다. */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class AutoConfirmPurchaseBatchJob {

	private static final int CHUNK_SIZE = 100;

	private final JobRepository jobRepository;
	private final PlatformTransactionManager transactionManager;

	@Bean
	public Job autoConfirmPurchaseJob(Step autoConfirmPurchaseStep) {
		return new JobBuilder("autoConfirmPurchaseJob", jobRepository)
			.start(autoConfirmPurchaseStep)
			.build();
	}

	/** 한 주문이 실패해도 나머지는 처리한다. 실패한 주문은 다음 실행 때 다시 대상이 된다. */
	@Bean
	public Step autoConfirmPurchaseStep(
		ListItemReader<UUID> autoConfirmTargetReader,
		ItemWriter<UUID> autoConfirmWriter
	) {
		return new StepBuilder("autoConfirmPurchaseStep", jobRepository)
			.<UUID, UUID>chunk(CHUNK_SIZE, transactionManager)
			.reader(autoConfirmTargetReader)
			.writer(autoConfirmWriter)
			.faultTolerant()
			.skip(Exception.class)
			.skipLimit(Integer.MAX_VALUE)
			.build();
	}

	/**
	 * 대상 주문 번호만 읽는다.
	 * StepScope라 Job을 실행할 때마다 새로 만들어지고, 그 시점의 현재 시각으로 다시 조회한다.
	 */
	@Bean
	@StepScope
	public ListItemReader<UUID> autoConfirmTargetReader(OrderCommandPort orderCommandPort) {
		return new ListItemReader<>(orderCommandPort.findAutoConfirmTargetIds(Instant.now()));
	}

	/** 주문을 하나씩 잠그고 다시 확인하므로, 조회한 뒤 환불된 주문을 덮어쓰지 않는다. */
	@Bean
	public ItemWriter<UUID> autoConfirmWriter(ConfirmPurchaseService confirmPurchaseService) {
		return orderIds -> {
			int confirmed = 0;
			for (UUID orderId : orderIds) {
				if (confirmPurchaseService.confirmAutomatically(orderId)) {
					confirmed++;
				}
			}
			log.info("자동 구매확정 {}건 처리 (대상 {}건)", confirmed, orderIds.size());
		};
	}
}

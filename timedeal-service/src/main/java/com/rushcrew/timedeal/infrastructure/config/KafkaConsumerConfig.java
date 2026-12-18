package com.rushcrew.timedeal.infrastructure.config;

import com.rushcrew.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.core.KafkaTemplate;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

@Configuration
public class KafkaConsumerConfig {

	@Value("${spring.kafka.bootstrap-servers}")
	private String bootstrapServers;

	@Bean
	public ConsumerFactory<String, String> consumerFactory() {
		Map<String, Object> props = new HashMap<>();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "timedeal-stock");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

		return new DefaultKafkaConsumerFactory<>(props);
	}

	@Bean
	public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
		KafkaTemplate<String, String> kafkaTemplate
	) {
		ConcurrentKafkaListenerContainerFactory<String, String> factory =
			new ConcurrentKafkaListenerContainerFactory<>();
		factory.setConsumerFactory(consumerFactory());
		factory.setCommonErrorHandler(errorHandler(kafkaTemplate));
		return factory;
	}

	/**
	 * 처리에 실패한 메시지는 1, 2, 4, 8, 16초 간격으로 다시 시도하고, 그래도 실패하면 "토픽.DLT"로 보낸다.
	 */
	private DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafkaTemplate) {
		ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(5);
		backOff.setInitialInterval(1_000);
		backOff.setMultiplier(2);
		DefaultErrorHandler errorHandler = new DefaultErrorHandler(
			new DeadLetterPublishingRecoverer(
				kafkaTemplate, (record, e) -> new TopicPartition(record.topic() + ".DLT", -1)),
			backOff);
		errorHandler.addNotRetryableExceptions(JsonProcessingException.class, BusinessException.class);
		return errorHandler;
	}
}

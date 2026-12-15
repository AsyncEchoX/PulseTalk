package com.shanyangcode.offlinedataservice.consumer;

import com.shanyangcode.common.constant.CommonConstant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.concurrent.TimeUnit;

/** Retry transient storage errors. Never acknowledge recovery until Kafka has accepted the copy. */
@Slf4j
@Configuration
public class StoreRecovery {
    @Bean
    DefaultErrorHandler storeErrorHandler(KafkaTemplate<String, String> kafka) {
        return new DefaultErrorHandler((record, failure) -> {
            try {
                kafka.send(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE + ".DLT", (String) record.key(),
                        (String) record.value()).get(10, TimeUnit.SECONDS);
                log.error("消息存储重试耗尽，已转入失败队列 partition={}, offset={}, cause={}",
                        record.partition(), record.offset(), failure.getClass().getSimpleName());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("失败队列投递中断", ex);
            } catch (Exception ex) {
                throw new IllegalStateException("失败队列暂不可用，保留消费位置", ex);
            }
        }, new FixedBackOff(1000L, 4L));
    }
}

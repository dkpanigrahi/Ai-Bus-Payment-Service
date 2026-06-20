package com.demo.kafka;

import com.demo.events.PaymentCompletedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

@Component
@Slf4j
public class PaymentEventPublisher {

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${kafka.topics.payment-completed:payment.completed}")
    private String paymentCompletedTopic;

    public void publishPaymentCompletedEvent(PaymentCompletedEvent event) {
        log.info("Publishing PaymentCompletedEvent - EventId: {}, Success: {}, TransactionId: {}",
                event.getEventId(), event.isSuccess(), event.getTransactionId());

        CompletableFuture<SendResult<String, Object>> future =
                kafkaTemplate.send(paymentCompletedTopic, event.getEventId(), event);

        future.whenComplete((result, ex) -> {
            if (ex == null) {
                log.info("PaymentCompletedEvent published. EventId: {}, Offset: {}",
                        event.getEventId(), result.getRecordMetadata().offset());
            } else {
                log.error("Failed to publish PaymentCompletedEvent. EventId: {}. Error: {}",
                        event.getEventId(), ex.getMessage(), ex);
                // In production: persist to outbox table and retry
            }
        });
    }
}
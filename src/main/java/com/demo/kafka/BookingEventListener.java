package com.demo.kafka;

import com.demo.events.BookingCreatedEvent;
import com.demo.service.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class BookingEventListener {

    @Autowired
    private PaymentService paymentService;

    /**
     * Step 2 of Saga: Listens for BookingCreatedEvent from Booking Service.
     * Creates a Razorpay order to initiate the payment.
     * The actual payment confirmation comes via the /verify endpoint (webhook/frontend callback).
     */
    @KafkaListener(
        topics = "${kafka.topics.booking-created:booking.created}",
        groupId = "${spring.kafka.consumer.group-id}",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void handleBookingCreatedEvent(
            @Payload BookingCreatedEvent event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset) {

        log.info("Received BookingCreatedEvent - EventId: {}, BookingId: {}, Amount: {}, " +
                 "UserId: {}, Topic: {}, Partition: {}, Offset: {}",
                event.getEventId(), event.getBookingId(), event.getTotalAmount(),
                event.getUserId(), topic, partition, offset);

        try {
            paymentService.processBookingCreatedEvent(event);
        } catch (Exception e) {
            log.error("Error processing BookingCreatedEvent for eventId: {}. Error: {}",
                    event.getEventId(), e.getMessage(), e);
            // Publish failure event so Booking Service can compensate
            paymentService.publishPaymentFailure(event, e.getMessage());
        }
    }
}
package com.demo.service;

import com.demo.dto.TransactionDetails;
import com.demo.entity.Ticket;
import com.demo.events.BookingCreatedEvent;
import com.demo.events.PaymentCompletedEvent;
import com.demo.kafka.PaymentEventPublisher;
import com.demo.repository.TicketRepository;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class PaymentService {

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private PaymentEventPublisher eventPublisher;

    @Value("${razorpay.key.id}")
    private String razorpayKeyId;

    @Value("${razorpay.key.secret}")
    private String razorpayKeySecret;

    /**
     * In-memory store for pending payment context (bookingEventId → event).
     * In production, use Redis or a DB-backed outbox table.
     */
    private final ConcurrentHashMap<String, BookingCreatedEvent> pendingPayments = new ConcurrentHashMap<>();

    // ─── Saga Step 2: Handle BookingCreatedEvent ───────────────────

    /**
     * Creates a Razorpay order when a BookingCreatedEvent is received.
     * Stores the event context so it can be resumed after payment verification.
     */
    public void processBookingCreatedEvent(BookingCreatedEvent event) {
        log.info("Processing BookingCreatedEvent. EventId: {}, Amount: {}",
                event.getEventId(), event.getTotalAmount());

        try {
            TransactionDetails txDetails = createRazorpayOrder(
                    (int) (event.getTotalAmount() * 100), // Razorpay uses paise
                    event.getEventId()
            );

            // Store pending context for later verification
            pendingPayments.put(txDetails.getOrderId(), event);

            log.info("Razorpay order created. OrderId: {}, EventId: {}",
                    txDetails.getOrderId(), event.getEventId());

        } catch (Exception e) {
            log.error("Failed to create Razorpay order for eventId: {}. Error: {}",
                    event.getEventId(), e.getMessage(), e);
            publishPaymentFailure(event, "Failed to create payment order: " + e.getMessage());
        }
    }

    // ─── Razorpay Order Creation ───────────────────────────────────

    public TransactionDetails createRazorpayOrder(int amountInPaise, String receiptRef) {
        log.info("Creating Razorpay order. Amount (paise): {}, Receipt: {}", amountInPaise, receiptRef);
        try {
            RazorpayClient razorpayClient = new RazorpayClient(razorpayKeyId, razorpayKeySecret);

            JSONObject orderRequest = new JSONObject();
            orderRequest.put("amount", amountInPaise);
            orderRequest.put("currency", "INR");
            orderRequest.put("receipt", receiptRef);
            orderRequest.put("payment_capture", 1);

            Order order = razorpayClient.orders.create(orderRequest);
            String orderId = order.get("id");

            log.info("Razorpay order created successfully. OrderId: {}", orderId);

            return new TransactionDetails(orderId, "INR", amountInPaise, razorpayKeyId);

        } catch (RazorpayException e) {
            log.error("Razorpay order creation failed: {}", e.getMessage(), e);
            throw new RuntimeException("Payment gateway error: " + e.getMessage());
        }
    }

    // ─── Payment Verification & Ticket Creation ───────────────────

    /**
     * Called after frontend confirms payment (Razorpay webhook / callback).
     * Verifies payment, creates tickets, publishes PaymentCompletedEvent (SUCCESS).
     */
    @Transactional
    public List<Ticket> verifyPaymentAndSaveTickets(
            String razorpayOrderId,
            String razorpayPaymentId,
            String razorpaySignature,
            List<Integer> bookingIds,
            List<String> passengerNames,
            List<Integer> seatNumbers,
            Integer busId,
            Integer userId,
            String dateStr) {

        log.info("Verifying payment. OrderId: {}, PaymentId: {}", razorpayOrderId, razorpayPaymentId);

        // Idempotency check
        if (ticketRepository.existsByTransactionId(razorpayPaymentId)) {
            log.warn("Duplicate payment verification attempt. PaymentId: {}", razorpayPaymentId);
            return ticketRepository.findByUserId(userId);
        }

        // Verify signature
        verifyRazorpaySignature(razorpayOrderId, razorpayPaymentId, razorpaySignature);

        LocalDate journeyDate = LocalDate.parse(dateStr);

        // Save tickets
        List<Ticket> tickets = new ArrayList<>();
        for (int i = 0; i < passengerNames.size(); i++) {
            Ticket ticket = new Ticket();
            ticket.setPassengerName(passengerNames.get(i));
            ticket.setSeatNo(i < seatNumbers.size() ? seatNumbers.get(i) : null);
            ticket.setDate(journeyDate);
            ticket.setUserId(userId);
            ticket.setBusId(busId);
            ticket.setTransactionId(razorpayPaymentId + "_" + i);
            tickets.add(ticket);
        }

        List<Ticket> savedTickets = ticketRepository.saveAll(tickets);
        log.info("Saved {} tickets for paymentId: {}", savedTickets.size(), razorpayPaymentId);

        // Retrieve the pending event context
        BookingCreatedEvent pendingEvent = pendingPayments.remove(razorpayOrderId);

        // Publish PaymentCompletedEvent (SUCCESS) → Booking Service will confirm bookings
        PaymentCompletedEvent completedEvent = PaymentCompletedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .paymentEventId(pendingEvent != null ? pendingEvent.getEventId() : razorpayOrderId)
                .success(true)
                .transactionId(razorpayPaymentId)
                .userId(userId)
                .userEmail(pendingEvent != null ? pendingEvent.getUserEmail() : null)
                .bookingIds(bookingIds)
                .journeyDate(journeyDate)
                .busId(busId)
                .passengerNames(passengerNames)
                .seatNumbers(seatNumbers)
                .build();

        eventPublisher.publishPaymentCompletedEvent(completedEvent);

        log.info("Payment verified and tickets saved. PaymentId: {}", razorpayPaymentId);
        return savedTickets;
    }

    /**
     * Publishes a PaymentCompletedEvent with success=false to trigger saga compensation.
     */
    public void publishPaymentFailure(BookingCreatedEvent bookingEvent, String errorMessage) {
        log.warn("Publishing payment failure for eventId: {}. Reason: {}",
                bookingEvent.getEventId(), errorMessage);

        PaymentCompletedEvent failureEvent = PaymentCompletedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .paymentEventId(bookingEvent.getEventId())
                .success(false)
                .errorMessage(errorMessage)
                .userId(bookingEvent.getUserId())
                .userEmail(bookingEvent.getUserEmail())
                .bookingIds(List.of(bookingEvent.getBookingId()))
                .journeyDate(bookingEvent.getJourneyDate())
                .busId(bookingEvent.getBusId())
                .build();

        eventPublisher.publishPaymentCompletedEvent(failureEvent);
    }

    // ─── Ticket Queries ────────────────────────────────────────────

    public List<Ticket> getTicketsByUser(int userId) {
        log.info("Fetching tickets for userId: {}", userId);
        return ticketRepository.findByUserId(userId);
    }

    public List<Ticket> getAllTickets() {
        log.info("Fetching all tickets");
        return ticketRepository.findAll();
    }

    // ─── Private Helpers ───────────────────────────────────────────

    private void verifyRazorpaySignature(String orderId, String paymentId, String signature) {
        try {
            String payload = orderId + "|" + paymentId;
            String expectedSignature = generateHmacSHA256(payload, razorpayKeySecret);

            if (!expectedSignature.equals(signature)) {
                log.error("Razorpay signature mismatch. OrderId: {}, PaymentId: {}", orderId, paymentId);
                throw new RuntimeException("Payment verification failed: Invalid signature");
            }

            log.debug("Razorpay signature verified for orderId: {}", orderId);

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error verifying Razorpay signature: {}", e.getMessage(), e);
            throw new RuntimeException("Payment verification error: " + e.getMessage());
        }
    }

    private String generateHmacSHA256(String data, String key) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        javax.crypto.spec.SecretKeySpec secretKeySpec =
                new javax.crypto.spec.SecretKeySpec(key.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
        mac.init(secretKeySpec);
        byte[] hashBytes = mac.doFinal(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder hexString = new StringBuilder();
        for (byte b : hashBytes) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) hexString.append('0');
            hexString.append(hex);
        }
        return hexString.toString();
    }
}
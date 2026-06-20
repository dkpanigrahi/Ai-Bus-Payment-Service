package com.demo.controller;

import com.demo.dto.ApiResponse;
import com.demo.dto.TicketDto;
import com.demo.dto.TransactionDetails;
import com.demo.entity.Ticket;
import com.demo.service.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/payments")
@Slf4j
public class PaymentController {

    @Autowired
    private PaymentService paymentService;

    /**
     * Create a Razorpay order for direct (non-saga) payment initiation.
     * Used when frontend needs an order ID before payment.
     */
    @PostMapping("/create-order")
    public ResponseEntity<ApiResponse<TransactionDetails>> createOrder(
            @RequestBody Map<String, Object> request) {

        int amount = Integer.parseInt(request.get("amount").toString()); // in rupees
        String receipt = request.getOrDefault("receipt", "receipt_" + System.currentTimeMillis()).toString();

        log.info("Create order request. Amount: {}, Receipt: {}", amount, receipt);

        TransactionDetails txDetails = paymentService.createRazorpayOrder(amount * 100, receipt);
        return ResponseEntity.ok(ApiResponse.success("Order created successfully", txDetails));
    }

    /**
     * Verify Razorpay payment and save tickets.
     * Called by frontend after successful payment.
     * This triggers the Saga SUCCESS path → Booking Service confirms bookings.
     */
    @PostMapping("/verify")
    public ResponseEntity<ApiResponse<List<TicketDto>>> verifyAndSaveTickets(
            @RequestBody Map<String, Object> request) {

        String razorpayOrderId   = request.get("razorpayOrderId").toString();
        String razorpayPaymentId = request.get("razorpayPaymentId").toString();
        String razorpaySignature = request.get("razorpaySignature").toString();
        Integer busId            = Integer.valueOf(request.get("busId").toString());
        Integer userId           = Integer.valueOf(request.get("userId").toString());
        String date              = request.get("date").toString();

        @SuppressWarnings("unchecked")
        List<Integer> bookingIds = ((List<Object>) request.get("bookingIds"))
                .stream().map(o -> Integer.valueOf(o.toString())).collect(Collectors.toList());

        @SuppressWarnings("unchecked")
        List<String> passengerNames = (List<String>) request.get("passengerNames");

        @SuppressWarnings("unchecked")
        List<Integer> seatNumbers = ((List<Object>) request.get("seatNumbers"))
                .stream().map(o -> Integer.valueOf(o.toString())).collect(Collectors.toList());

        log.info("Payment verify request. OrderId: {}, PaymentId: {}, UserId: {}, BookingIds: {}",
                razorpayOrderId, razorpayPaymentId, userId, bookingIds);

        List<Ticket> tickets = paymentService.verifyPaymentAndSaveTickets(
                razorpayOrderId, razorpayPaymentId, razorpaySignature,
                bookingIds, passengerNames, seatNumbers, busId, userId, date);

        List<TicketDto> ticketDtos = tickets.stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());

        return ResponseEntity.ok(ApiResponse.success("Payment verified and tickets generated", ticketDtos));
    }

    @GetMapping("/tickets/user/{userId}")
    public ResponseEntity<ApiResponse<List<TicketDto>>> getTicketsByUser(@PathVariable int userId) {
        log.info("Fetching tickets for userId: {}", userId);
        List<TicketDto> tickets = paymentService.getTicketsByUser(userId).stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success(tickets));
    }

    @GetMapping("/tickets")
    public ResponseEntity<ApiResponse<List<TicketDto>>> getAllTickets() {
        log.info("Fetching all tickets");
        List<TicketDto> tickets = paymentService.getAllTickets().stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success(tickets));
    }

    private TicketDto mapToDto(Ticket ticket) {
        return TicketDto.builder()
                .id(ticket.getId())
                .passengerName(ticket.getPassengerName())
                .seatNo(ticket.getSeatNo())
                .date(ticket.getDate())
                .transactionId(ticket.getTransactionId())
                .build();
    }
}
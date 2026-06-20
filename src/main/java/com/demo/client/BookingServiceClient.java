package com.demo.client;

import com.demo.dto.ApiResponse;
import com.demo.dto.BookingDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(
    name = "booking-service",
    fallback = BookingServiceClient.BookingServiceFallback.class
)
public interface BookingServiceClient {

    @GetMapping("/api/bookings/{id}")
    ResponseEntity<ApiResponse<BookingDto>> getBookingById(@PathVariable("id") int id);

    @Component
    @Slf4j
    class BookingServiceFallback implements BookingServiceClient {

        @Override
        public ResponseEntity<ApiResponse<BookingDto>> getBookingById(int id) {
            log.warn("Fallback triggered for getBookingById in payment-service - bookingId: {}", id);
            return ResponseEntity.ok(ApiResponse.error("Booking service is temporarily unavailable"));
        }
    }
}
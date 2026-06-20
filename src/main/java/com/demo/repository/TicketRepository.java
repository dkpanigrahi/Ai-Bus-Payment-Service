package com.demo.repository;

import com.demo.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TicketRepository extends JpaRepository<Ticket, Integer> {

    List<Ticket> findByUserId(Integer userId);

    List<Ticket> findByBusId(Integer busId);

    Optional<Ticket> findByTransactionId(String transactionId);

    boolean existsByTransactionId(String transactionId);
}
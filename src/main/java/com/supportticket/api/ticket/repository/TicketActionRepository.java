package com.supportticket.api.ticket.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.supportticket.api.ticket.entity.TicketAction;

public interface TicketActionRepository extends JpaRepository<TicketAction, Long> {

}

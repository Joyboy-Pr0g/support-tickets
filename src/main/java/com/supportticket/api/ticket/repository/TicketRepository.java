package com.supportticket.api.ticket.repository;

import java.util.Collection;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketStatus;

public interface TicketRepository extends JpaRepository<Ticket, Long>, JpaSpecificationExecutor<Ticket> {
    Optional<Ticket> findByIdAndReporterId(Long id, Long reporterId);

    Optional<Ticket> findByIdAndAssigneeId(Long id, Long assigneId);

    long countByReporterIdAndStatusIn(Long reporterId, Collection<TicketStatus> statuses);
}

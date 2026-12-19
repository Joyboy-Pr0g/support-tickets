package com.supportticket.api.ticket.repository;

import java.util.Collection;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketStatus;

public interface TicketRepository extends JpaRepository<Ticket, Long>, JpaSpecificationExecutor<Ticket> {
    Optional<Ticket> findByIdAndReporterId(Long id, Long reporterId);

    long countByReporterIdAndStatusIn(Long reporterId, Collection<TicketStatus> statuses);

    @EntityGraph(attributePaths = { "reporter", "assignee" })
    @Query("SELECT t FROM Ticket t WHERE t.id =:id")
    Optional<Ticket> findWithUserById(@Param("id") Long id);

}

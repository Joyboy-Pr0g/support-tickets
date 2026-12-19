package com.supportticket.api.tag.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.supportticket.api.tag.entity.TicketTag;

public interface TicketTagRepository extends JpaRepository<TicketTag, Long> {
    @Query("""
            SELECT tt FROM TicketTag tt
            JOIN FETCH tt.tag t WHERE tt.ticket.id = :ticketId
            AND t.deletedAt IS NULL ORDER BY t.name
            """)
    List<TicketTag> findWithTagByTicketId(@Param("ticketId") Long ticketId);
}

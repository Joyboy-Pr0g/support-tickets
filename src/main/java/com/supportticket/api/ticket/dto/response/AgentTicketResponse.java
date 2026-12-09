package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.dto.response.UserSummary;

import java.time.Instant;

public record AgentTicketResponse(
        Long id,
        String title,
        String description,
        UserSummary reporter,
        TicketStatus status,
        TicketPriority priority,
        TicketCategory category,
        String aiSummary,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

}

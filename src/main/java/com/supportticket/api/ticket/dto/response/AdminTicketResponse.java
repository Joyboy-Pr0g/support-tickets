package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.AiStatus;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.dto.response.UserSummary;

import java.time.Instant;

public record AdminTicketResponse(Long id,
        String title,
        String description,
        UserSummary reporter,
        UserSummary assignee,
        TicketStatus status,
        TicketPriority priority,
        TicketCategory category,
        AiStatus aiStatus,
        TicketPriority aiSuggestedPriority,
        TicketCategory aiSuggestedCategory,
        String aiSummary,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

}

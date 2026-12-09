package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.TicketStatus;
import java.time.Instant;

public record CustomerTicketResponse(
        Long id,
        String title,
        String description,
        TicketStatus status,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

}

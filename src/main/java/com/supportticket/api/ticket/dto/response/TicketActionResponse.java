package com.supportticket.api.ticket.dto.response;

import java.time.Instant;
import com.supportticket.api.ticket.entity.TicketActionType;

public record TicketActionResponse(
        Long id,
        TicketActionType action,
        String oldValue,
        String newValue,
        Instant createdAt) {

}

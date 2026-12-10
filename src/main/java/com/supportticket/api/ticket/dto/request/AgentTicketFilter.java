package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.common.request.CursorRequest;
import com.supportticket.api.ticket.entity.TicketCategory;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;

public record AgentTicketFilter(
                String search,
                TicketStatus status,
                TicketPriority priority,
                TicketCategory category,
                @Min(10) @Max(100) Integer size,
                String cursor) implements CursorRequest {

}

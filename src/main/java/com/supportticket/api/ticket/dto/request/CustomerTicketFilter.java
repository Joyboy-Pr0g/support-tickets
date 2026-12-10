package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.common.request.CursorRequest;
import com.supportticket.api.ticket.entity.TicketStatus;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;

public record CustomerTicketFilter(
                String search,
                TicketStatus status,
                @Min(10) @Max(100) Integer size,
                String cursor) implements CursorRequest {

}

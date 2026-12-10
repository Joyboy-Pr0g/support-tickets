package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.common.request.CursorRequest;
import com.supportticket.api.ticket.entity.AiStatus;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

public record AdminTicketFilter(
                String search,
                TicketStatus status,
                TicketPriority priority,
                TicketCategory category,
                @Positive Long reporterId,
                @Positive Long assigneeId,
                AiStatus aiStatus,
                @Min(10) @Max(100) Integer size,
                String cursor) implements CursorRequest {

}

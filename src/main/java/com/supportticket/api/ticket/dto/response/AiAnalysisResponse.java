package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.AiStatus;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;

public record AiAnalysisResponse(
        AiStatus aiStatus,
        TicketPriority aiSuggestedPriority,
        TicketCategory aiSuggestedCategory) {

}

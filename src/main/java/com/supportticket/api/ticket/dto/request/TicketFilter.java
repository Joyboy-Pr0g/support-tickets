package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.common.request.CursorRequest;
import com.supportticket.api.ticket.entity.AiStatus;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;

public interface TicketFilter extends CursorRequest {
    String search();

    TicketStatus status();

    default TicketPriority priority() {
        return null;
    }

    default TicketCategory category() {
        return null;
    }

    default AiStatus aiStatus() {
        return null;
    }

    default Long reporterId() {
        return null;
    }

    default Long assigneeId() {
        return null;
    }
}

package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.user.dto.response.UserSummary;

public record StaffTicketInfo(
                UserSummary reporter,
                TicketPriority priority,
                TicketCategory category,
                String aiSummary) {
}
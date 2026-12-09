package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.ticket.entity.TicketPriority;

import jakarta.validation.constraints.NotNull;

public record ChangePriorityRerquest(
        @NotNull TicketPriority priority,
        @NotNull Long version) {
}
package com.supportticket.api.ticket.dto.request;

import jakarta.validation.constraints.NotNull;
import com.supportticket.api.ticket.entity.TicketCategory;

public record ChangeCategoryRequest(
        @NotNull TicketCategory category,
        @NotNull Long version) {
}
package com.supportticket.api.ticket.dto.request;

import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record AdminTicketCreateRequest(
                @NotBlank @Size(max = 200) String title,
                @NotBlank @Size(max = 500) String description,
                @NotNull TicketPriority priority,
                @NotNull TicketCategory category,
                @NotNull @Positive Long reporterId) {

}

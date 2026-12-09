package com.supportticket.api.ticket.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AdminAssignRequest(
        @NotNull Long version,
        @NotNull @Positive Long assigneeId) {

}

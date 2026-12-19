package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.dto.response.UserSummary;
import java.time.Instant;

public record TicketResponse(Long id,
                String title,
                String description,
                TicketStatus status,
                UserSummary assignee,
                StaffTicketInfo staffInfo,
                AiAnalysisResponse aiAnalysisResponse,
                Long version,
                Instant createdAt,
                Instant updatedAt) {

}

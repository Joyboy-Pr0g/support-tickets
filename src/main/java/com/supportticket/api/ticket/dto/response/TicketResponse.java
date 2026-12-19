package com.supportticket.api.ticket.dto.response;

import com.supportticket.api.tag.dto.response.TagSummary;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.dto.response.UserSummary;
import java.time.Instant;
import java.util.List;

public record TicketResponse(Long id,
                String title,
                String description,
                TicketStatus status,
                UserSummary assignee,
                StaffTicketInfo staffInfo,
                AiAnalysisResponse aiAnalysisResponse,
                Long version,
                List<TagSummary> tags,
                Instant createdAt,
                Instant updatedAt) {

}

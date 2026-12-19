package com.supportticket.api.ticket.mapper;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.supportticket.api.tag.dto.response.TagSummary;
import com.supportticket.api.ticket.dto.response.AiAnalysisResponse;
import com.supportticket.api.ticket.dto.response.StaffTicketInfo;
import com.supportticket.api.ticket.dto.response.TicketActionResponse;
import com.supportticket.api.ticket.dto.response.TicketResponse;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketAction;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Component
public class TicketMapper {
    private static final Set<Role> ADMIN_ROLES = EnumSet.of(Role.ADMIN, Role.SUB_ADMIN);
    private static final Set<Role> STAFF_ROLES = EnumSet.of(Role.ADMIN, Role.SUB_ADMIN, Role.AGENT);
    private static final int PREVIEW_LENGTH = 150;
    private final UserMapper userMapper;

    public TicketResponse toResponse(Ticket ticket, Role role, List<TagSummary> tags) {
        return toResponse(ticket, false, role, tags);
    }

    public TicketResponse toResponse(Ticket ticket, Boolean isPreview, Role role, List<TagSummary> tags) {
        return new TicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                isPreview ? preview(ticket.getDescription()) : ticket.getDescription(),
                ticket.getStatus(),
                ADMIN_ROLES.contains(role) ? userMapper.toSummary(ticket.getAssignee()) : null,
                STAFF_ROLES.contains(role) ? staffInfo(ticket) : null,
                ADMIN_ROLES.contains(role) ? aiResponse(ticket) : null,
                ticket.getVersion(),
                tags,
                ticket.getCreatedAt(),
                ticket.getUpdatedAt());
    }

    public TicketActionResponse toActionRespone(TicketAction action) {
        return new TicketActionResponse(
                action.getId(),
                action.getAction(),
                action.getOldValue(),
                action.getNewValue(),
                action.getCreatedAt());
    }

    private AiAnalysisResponse aiResponse(Ticket ticket) {
        return new AiAnalysisResponse(
                ticket.getAiStatus(),
                ticket.getAiSuggestedPriority(),
                ticket.getAiSuggestedCategory());
    }

    private StaffTicketInfo staffInfo(Ticket ticket) {
        return new StaffTicketInfo(
                userMapper.toSummary(ticket.getReporter()),
                ticket.getPriority(),
                ticket.getCategory(),
                ticket.getAiSummary());
    }

    private static String preview(String text) {
        if (text == null || text.length() <= PREVIEW_LENGTH) {
            return text;
        }

        return text.substring(0, PREVIEW_LENGTH).stripTrailing() + "...";
    }
}

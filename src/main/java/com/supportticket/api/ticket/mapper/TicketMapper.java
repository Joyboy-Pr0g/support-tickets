package com.supportticket.api.ticket.mapper;

import org.springframework.stereotype.Component;

import com.supportticket.api.ticket.dto.response.AdminTicketResponse;
import com.supportticket.api.ticket.dto.response.AgentTicketResponse;
import com.supportticket.api.ticket.dto.response.CustomerTicketResponse;
import com.supportticket.api.ticket.dto.response.TicketActionResponse;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketAction;
import com.supportticket.api.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Component
public class TicketMapper {
    private static final int PREVIEW_LENGTH = 150;
    private final UserMapper userMapper;

    public AdminTicketResponse toAdmin(Ticket ticket) {
        return toAdmin(ticket, false);
    }

    public AdminTicketResponse toAdmin(Ticket ticket, Boolean isPreview) {
        return new AdminTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                isPreview ? preview(ticket.getDescription()) : ticket.getDescription(),
                userMapper.toSummary(ticket.getReporter()),
                userMapper.toSummary(ticket.getAssignee()),
                ticket.getStatus(),
                ticket.getPriority(),
                ticket.getCategory(),
                ticket.getAiStatus(),
                ticket.getAiSuggestedPriority(),
                ticket.getAiSuggestedCategory(),
                ticket.getAiSummary(),
                ticket.getVersion(),
                ticket.getCreatedAt(),
                ticket.getUpdatedAt());
    }

    public AgentTicketResponse toAgent(Ticket ticket) {
        return toAgent(ticket, false);
    }

    public AgentTicketResponse toAgent(Ticket ticket, Boolean isPreview) {
        return new AgentTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                isPreview ? preview(ticket.getDescription()) : ticket.getDescription(),
                userMapper.toSummary(ticket.getReporter()),
                ticket.getStatus(),
                ticket.getPriority(),
                ticket.getCategory(),
                ticket.getAiSummary(),
                ticket.getVersion(),
                ticket.getCreatedAt(),
                ticket.getUpdatedAt());
    }

    public CustomerTicketResponse toCustomer(Ticket ticket) {
        return toCustomer(ticket, false);
    }

    public CustomerTicketResponse toCustomer(Ticket ticket, Boolean isPreview) {
        return new CustomerTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                isPreview ? preview(ticket.getDescription()) : ticket.getDescription(),
                ticket.getStatus(),
                ticket.getVersion(),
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

    private static String preview(String text) {
        if (text == null || text.length() <= PREVIEW_LENGTH) {
            return text;
        }

        return text.substring(0, PREVIEW_LENGTH).stripTrailing() + "...";
    }
}

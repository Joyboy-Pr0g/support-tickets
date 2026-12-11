package com.supportticket.api.ticket.mapper;

import org.springframework.stereotype.Component;

import com.supportticket.api.ticket.dto.response.AdminTicketResponse;
import com.supportticket.api.ticket.dto.response.AgentTicketResponse;
import com.supportticket.api.ticket.dto.response.CustomerTicketResponse;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Component
public class TicketMapper {

    private final UserMapper userMapper;

    public AdminTicketResponse toAdmin(Ticket ticket) {
        return new AdminTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                ticket.getDescription(),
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
        return new AgentTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                ticket.getDescription(),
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
        return new CustomerTicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                ticket.getDescription(),
                ticket.getStatus(),
                ticket.getVersion(),
                ticket.getCreatedAt(),
                ticket.getUpdatedAt());
    }
}

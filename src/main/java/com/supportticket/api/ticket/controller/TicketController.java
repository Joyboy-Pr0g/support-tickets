package com.supportticket.api.ticket.controller;

import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.ticket.dto.request.AdminAssignRequest;
import com.supportticket.api.ticket.dto.request.AdminTicketCreateRequest;
import com.supportticket.api.ticket.dto.request.AdminTicketFilter;
import com.supportticket.api.ticket.dto.request.AgentTicketFilter;
import com.supportticket.api.ticket.dto.request.ChangeCategoryRequest;
import com.supportticket.api.ticket.dto.request.ChangePriorityRequest;
import com.supportticket.api.ticket.dto.request.CreateTicketRequest;
import com.supportticket.api.ticket.dto.request.CustomerTicketFilter;
import com.supportticket.api.ticket.dto.response.AdminTicketResponse;
import com.supportticket.api.ticket.dto.response.AgentTicketResponse;
import com.supportticket.api.ticket.dto.response.CustomerTicketResponse;
import com.supportticket.api.ticket.dto.response.TicketActionResponse;
import com.supportticket.api.ticket.service.TicketService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
public class TicketController {
    private final TicketService service;

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<CustomerTicketResponse> create(@AuthenticationPrincipal UserPrincipal me,
            @Valid @RequestBody CreateTicketRequest request) {
        CustomerTicketResponse created = service.create(me, request);
        return ResponseEntity.created(URI.create("/api/tickets/" + created.id() + "/customer")).body(created);
    }

    @PostMapping("/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<AdminTicketResponse> adminTicketCreate(@AuthenticationPrincipal UserPrincipal me,
            @Valid @RequestBody AdminTicketCreateRequest request) {
        AdminTicketResponse created = service.adminTicketCreate(me, request);
        return ResponseEntity.created(URI.create("/api/tickets/" + created.id() + "/admin")).body(created);
    }

    @PatchMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse assign(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id,
            @Valid @RequestBody AdminAssignRequest request) {
        return service.assign(me, id, request);
    }

    @GetMapping("/{id}/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse getByIdForAdmin(@PathVariable Long id) {
        return service.getByIdForAdmin(id);
    }

    @GetMapping("/{id}/agent")
    @PreAuthorize("hasRole('AGENT')")
    public AgentTicketResponse getByIdForAgent(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.getByIdForAgent(me, id);
    }

    @GetMapping("/{id}/customer")
    @PreAuthorize("hasRole('CUSTOMER')")
    public CustomerTicketResponse getByIdForCustomer(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.getByIdForCustomer(me, id);
    }

    @PatchMapping("{id}/resolve")
    @PreAuthorize("hasRole('AGENT')")
    public AgentTicketResponse resolve(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.resolve(me, id);
    }

    @PatchMapping("{id}/close/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse adminCloseTicket(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.adminCloseTicket(me, id);
    }

    @PatchMapping("{id}/close/customer")
    @PreAuthorize("hasRole('CUSTOMER')")
    public CustomerTicketResponse customerCloseTicket(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id) {
        return service.customerCloseTicket(me, id);
    }

    @PatchMapping("{id}/reject-resolve")
    @PreAuthorize("hasRole('CUSTOMER')")
    public CustomerTicketResponse rejectResolve(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id) {
        return service.rejectResolve(me, id);
    }

    @PatchMapping("{id}/reopen")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse reOpen(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id) {
        return service.reOpen(me, id);
    }

    @PatchMapping("{id}/priority")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse changePriority(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id, @Valid @RequestBody ChangePriorityRequest request) {
        return service.changePriority(me, id, request);
    }

    @PatchMapping("{id}/category")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public AdminTicketResponse changeCategory(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id, @Valid @RequestBody ChangeCategoryRequest request) {
        return service.changeCategory(me, id, request);
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('CUSTOMER')")
    public PageResponse<CustomerTicketResponse> listForCustomer(@AuthenticationPrincipal UserPrincipal me,
            @Valid @ModelAttribute CustomerTicketFilter filter) {
        return service.listForCustomer(me, filter);
    }

    @GetMapping("/agent")
    @PreAuthorize("hasRole('AGENT')")
    public PageResponse<AgentTicketResponse> listForAgent(@AuthenticationPrincipal UserPrincipal me,
            @Valid @ModelAttribute AgentTicketFilter filter) {
        return service.listForAgent(me, filter);
    }

    @GetMapping("/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<AdminTicketResponse> listForAdmin(@Valid @ModelAttribute AdminTicketFilter filter) {
        return service.listForAdmin(filter);
    }

    @GetMapping("/{id}/actions")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<TicketActionResponse> getTicket(@PathVariable Long id) {
        return service.getTicketActions(id);
    }

}

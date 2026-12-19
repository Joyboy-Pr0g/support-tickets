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
import com.supportticket.api.ticket.dto.response.TicketResponse;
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
    public ResponseEntity<TicketResponse> create(@AuthenticationPrincipal UserPrincipal me,
            @Valid @RequestBody CreateTicketRequest request) {
        TicketResponse created = service.create(me, request);
        return ResponseEntity.created(URI.create("/api/tickets/" + created.id())).body(created);
    }

    @PostMapping("/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<TicketResponse> adminTicketCreate(@AuthenticationPrincipal UserPrincipal me,
            @Valid @RequestBody AdminTicketCreateRequest request) {
        TicketResponse created = service.adminTicketCreate(me, request);
        return ResponseEntity.created(URI.create("/api/tickets/" + created.id())).body(created);
    }

    @PatchMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public TicketResponse assign(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id,
            @Valid @RequestBody AdminAssignRequest request) {
        return service.assign(me, id, request);
    }

    @GetMapping("/{id}")
    public TicketResponse getById(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.getById(me, id);
    }

    @PatchMapping("{id}/resolve")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN','AGENT')")
    public TicketResponse resolve(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.resolve(me, id);
    }

    @PatchMapping("{id}/close")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN', 'CUSTOMER')")
    public TicketResponse adminCloseTicket(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.close(me, id);
    }

    @PatchMapping("{id}/reject-resolve")
    @PreAuthorize("hasRole('CUSTOMER')")
    public TicketResponse rejectResolve(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id) {
        return service.rejectResolve(me, id);
    }

    @PatchMapping("{id}/reopen")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public TicketResponse reOpen(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id) {
        return service.reOpen(me, id);
    }

    @PatchMapping("{id}/priority")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public TicketResponse changePriority(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id, @Valid @RequestBody ChangePriorityRequest request) {
        return service.changePriority(me, id, request);
    }

    @PatchMapping("{id}/category")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public TicketResponse changeCategory(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long id, @Valid @RequestBody ChangeCategoryRequest request) {
        return service.changeCategory(me, id, request);
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('CUSTOMER')")
    public PageResponse<TicketResponse> listForCustomer(@AuthenticationPrincipal UserPrincipal me,
            @Valid @ModelAttribute CustomerTicketFilter filter) {
        return service.listForCustomer(me, filter);
    }

    @GetMapping("/agent")
    @PreAuthorize("hasRole('AGENT')")
    public PageResponse<TicketResponse> listForAgent(@AuthenticationPrincipal UserPrincipal me,
            @Valid @ModelAttribute AgentTicketFilter filter) {
        return service.listForAgent(me, filter);
    }

    @GetMapping("/admin")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<TicketResponse> listForAdmin(@AuthenticationPrincipal UserPrincipal me, @Valid @ModelAttribute AdminTicketFilter filter) {
        return service.listForAdmin(me,filter);
    }

    @GetMapping("/{id}/actions")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<TicketActionResponse> getTicket(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long id) {
        return service.getTicketActions(me,id);
    }

}

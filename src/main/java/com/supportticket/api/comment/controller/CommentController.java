package com.supportticket.api.comment.controller;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.supportticket.api.comment.dto.request.CreateCommentRequest;
import com.supportticket.api.comment.dto.request.EditCommentRequest;
import com.supportticket.api.comment.dto.response.CommentHistoryResponse;
import com.supportticket.api.comment.dto.response.CommentResponse;
import com.supportticket.api.comment.service.CommentService;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.security.UserPrincipal;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/tickets/{ticketId}/comments")
@RequiredArgsConstructor
public class CommentController {
    private final CommentService service;

    @PostMapping
    public ResponseEntity<CommentResponse> create(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long ticketId, @Valid @RequestBody CreateCommentRequest request) {
        CommentResponse created = service.create(me, ticketId, request);
        return ResponseEntity.created(URI.create("/api/tickets/" + ticketId + "/comments/" + created.id()))
                .body(created);
    }

    @GetMapping
    public PageResponse<CommentResponse> getComments(@AuthenticationPrincipal UserPrincipal me,
            @PathVariable Long ticketId, @RequestParam(required = false) String cursor) {
        return service.getComments(me, ticketId, cursor);
    }

    @PatchMapping("/{id}")
    public CommentResponse edit(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long ticketId,
            @PathVariable Long id, @Valid @RequestBody EditCommentRequest request) {
        return service.edit(me, id, ticketId, request);
    }

    @DeleteMapping("/{id}")
    public CommentResponse delete(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long ticketId,
            @PathVariable Long id) {
        return service.delete(me, id, ticketId);
    }

    @PatchMapping("/{id}/redact")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public ResponseEntity<Void> redact(@AuthenticationPrincipal UserPrincipal me, @PathVariable Long ticketId,
            @PathVariable Long id) {
        service.redact(me, id,ticketId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
    public PageResponse<CommentHistoryResponse> getHistory(@PathVariable Long ticketId, @PathVariable Long id) {
        return service.getCommentHistory(id,ticketId);
    }
}

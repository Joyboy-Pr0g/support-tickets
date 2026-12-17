package com.supportticket.api.comment.service;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.supportticket.api.comment.dto.request.CreateCommentRequest;
import com.supportticket.api.comment.dto.request.EditCommentRequest;
import com.supportticket.api.comment.dto.response.CommentHistoryResponse;
import com.supportticket.api.comment.dto.response.CommentResponse;
import com.supportticket.api.comment.entity.Comment;
import com.supportticket.api.comment.entity.CommentAction;
import com.supportticket.api.comment.entity.CommentHistory;
import com.supportticket.api.comment.exception.CommentConflictException;
import com.supportticket.api.comment.mapper.CommentMapper;
import com.supportticket.api.comment.repository.CommentHistoryRepository;
import com.supportticket.api.comment.repository.CommentRepository;
import com.supportticket.api.comment.specification.CommentSpecification;
import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.ticket.repository.TicketRepository;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CommentService {
    private final static Sort NEW_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    private final static Set<Role> ADMIN_ROLES = EnumSet.of(Role.ADMIN, Role.SUB_ADMIN);
    private final static Set<TicketStatus> CUSTOMER_WRITE_STATUSES = EnumSet.of(TicketStatus.OPEN,
            TicketStatus.ASSIGNED);
    private final static Set<TicketStatus> STAFF_WRITE_STATUSES = EnumSet.of(TicketStatus.ASSIGNED,
            TicketStatus.RESOLVED);
    private final static int SIZE = 20;
    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final CommentRepository commentRepository;
    private final CommentHistoryRepository chRepository;
    private final CommentMapper commentMapper;
    private final Clock clock;

    @Transactional
    public CommentResponse create(UserPrincipal me, Long ticketId, CreateCommentRequest request) {
        Ticket ticket = findVisibleTicket(me, ticketId);
        boolean customer = me.getRole() == Role.CUSTOMER;

        Set<TicketStatus> allowed = customer ? CUSTOMER_WRITE_STATUSES : STAFF_WRITE_STATUSES;
        if (!allowed.contains(ticket.getStatus())) {
            throw new BusinessRuleException(customer && ticket.getStatus() == TicketStatus.RESOLVED
                    ? "To continue chatting, reject the ticket resolution"
                    : "Comments are not allowed on " + ticket.getStatus() + " tickets");
        }
        boolean internal = !customer && request.internal() != null && request.internal();
        User author = userRepository.getReferenceById(me.getId());
        return commentMapper
                .toResponse(
                        commentRepository.save(new Comment(ticket, author, request.body().trim(), internal)));
    }

    @Transactional
    public CommentResponse edit(UserPrincipal me, Long id, Long ticketId, EditCommentRequest request) {
        Ticket ticket = findVisibleTicket(me, ticketId);
        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new BusinessRuleException("Ticket is already closed");
        }

        Comment comment = findOrThrow(id, ticket.getId(), me.getId());
        String oldBody = comment.getBody();
        if(!Objects.equals(comment.getVersion(), request.version())) {
            throw new CommentConflictException("This comment was changed by someone else. Refresh to see the latest version.");
        }
        comment.edit(request.body().trim(), Instant.now(clock));

        User actedBy = userRepository.getReferenceById(me.getId());
        createCommentHistory(comment, CommentAction.EDITED, oldBody, actedBy);

        commentRepository.flush();
        return commentMapper.toResponse(comment);
    }

    @Transactional
    public CommentResponse delete(UserPrincipal me, Long id, Long ticketId) {
        Ticket ticket = findVisibleTicket(me, ticketId);
        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new BusinessRuleException("Ticket is already closed");
        }

        Comment comment = findOrThrow(id, ticket.getId(), me.getId());
        String oldBody = comment.getBody();
        User actedBy = userRepository.getReferenceById(me.getId());
        comment.delete(Instant.now(clock));
        createCommentHistory(comment, CommentAction.DELETED, oldBody, actedBy);

        commentRepository.flush();
        return commentMapper.toResponse(comment);
    }

    @Transactional
    public void redact(UserPrincipal me, Long id, Long ticketId) {
        chRepository.clearOldBodyById(id);
        Comment comment = commentRepository.findByIdAndTicketId(id,ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found"));
        User actedBy = userRepository.getReferenceById(me.getId());
        createCommentHistory(comment, CommentAction.REDACTED, null, actedBy);
        comment.redact(Instant.now(clock));

        commentRepository.flush();
    }

    public PageResponse<CommentResponse> getComments(UserPrincipal me, Long ticketId, String cursor) {
        Ticket ticket = findVisibleTicket(me, ticketId);

        return list(cursor, ticket.getId(), me.getRole() == Role.CUSTOMER);

    }

    public PageResponse<CommentHistoryResponse> getCommentHistory(Long commentId, Long ticketId) {
        Comment comment = commentRepository.findByIdAndTicketId(commentId,ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found"));
        List<CommentHistoryResponse> chs = chRepository.findByCommentIdOrderByCreatedAtDescIdDesc(comment.getId())
                .stream()
                .map(commentMapper::history).toList();

        return new PageResponse<>(chs, null, false);
    }

    private PageResponse<CommentResponse> list(String cursor, Long ticketId, boolean isCustomer) {
        CursorUtils.CursorDate cursorDate = CursorUtils.decode(cursor);
        var comments = commentRepository.findBy(CommentSpecification.paginate(isCustomer, ticketId, cursorDate),
                q -> q.sortBy(NEW_FIRST).limit(SIZE + 1).project("author").all());

        CursorUtils.CursorPage<Comment> cursorPage = CursorUtils.buildCursorPage(comments, SIZE);

        List<CommentResponse> content = cursorPage.list().stream().map(commentMapper::toResponse).toList();

        return new PageResponse<>(content, cursorPage.cursor(), cursorPage.hasNext());
    }

    private void createCommentHistory(Comment comment, CommentAction action, String oldBody, User actedBy) {
        chRepository.save(new CommentHistory(comment, action, oldBody, actedBy));
    }

    private Comment findOrThrow(Long id, Long ticketId, Long authorId) {
        return commentRepository.findByIdAndTicketIdAndAuthorId(id, ticketId, authorId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found"));
    }

    private Ticket findTicketOrThrow(Long id) {
        return ticketRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
    }

    private Ticket findVisibleTicket(UserPrincipal me, Long ticketId) {
        Ticket ticket = findTicketOrThrow(ticketId);

        if (ADMIN_ROLES.contains(me.getRole())) {
            return ticket;
        }

        User owner = me.getRole() == Role.CUSTOMER ? ticket.getReporter() : ticket.getAssignee();
        if (owner == null || !Objects.equals(me.getId(), owner.getId())) {
            throw new ResourceNotFoundException("Ticket not found");
        }
        return ticket;
    }
}

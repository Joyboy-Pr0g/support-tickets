package com.supportticket.api.ticket.service;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.ticket.dto.request.TicketFilter;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.common.utils.NullChecker;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.tag.dto.response.TagSummary;
import com.supportticket.api.tag.entity.Tag;
import com.supportticket.api.tag.entity.TicketTag;
import com.supportticket.api.tag.repository.TagRepository;
import com.supportticket.api.tag.repository.TicketTagRepository;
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
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketAction;
import com.supportticket.api.ticket.entity.TicketActionType;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.ticket.exception.TicketConflictException;
import com.supportticket.api.ticket.exception.TicketLimitExceededException;
import com.supportticket.api.ticket.mapper.TicketMapper;
import com.supportticket.api.ticket.repository.TicketActionRepository;
import com.supportticket.api.ticket.repository.TicketRepository;
import com.supportticket.api.ticket.specification.TicketSpecification;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketService {
    private static final Sort NEWS_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    private static final Set<Role> ADMIN_ROLES = EnumSet.of(Role.ADMIN, Role.SUB_ADMIN);
    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final TicketActionRepository ticketActionRepository;
    private final TagRepository tagRepository;
    private final TicketTagRepository ttRepository;
    private final TicketMapper ticketMapper;
    private static final Set<TicketStatus> ACTIVE_STATUSES = EnumSet.of(TicketStatus.OPEN, TicketStatus.ASSIGNED,
            TicketStatus.RESOLVED);

    @Transactional
    public TicketResponse create(UserPrincipal me, CreateTicketRequest request) {
        User reporter = lockReporter(me.getId());
        if (ticketRepository.countByReporterIdAndStatusIn(reporter.getId(), ACTIVE_STATUSES) >= 3) {
            throw new TicketLimitExceededException("You can not have more than 3 open tickets");
        }

        Ticket newTicket = new Ticket(request.title().trim(), request.description().trim(), reporter);
        Ticket ticket = ticketRepository.save(newTicket);
        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.CREATED, reporter));

        return ticketMapper.toResponse(ticket, me.getRole(), List.of());
    }

    @Transactional
    public TicketResponse adminTicketCreate(UserPrincipal me, AdminTicketCreateRequest request) {
        User reporter = userRepository.findById(request.reporterId())
                .orElseThrow(() -> new ResourceNotFoundException("user not found"));

        if (reporter.getRole() != Role.CUSTOMER) {
            throw new BusinessRuleException("You can not create tickets to non customer users");
        }
        if (!reporter.isEnabled()) {
            throw new BusinessRuleException("This user is not enabled");
        }

        Ticket newTicket = new Ticket(request.title().trim(), request.description().trim(),
                request.priority(), request.category(), reporter);
        Ticket ticket = ticketRepository.save(newTicket);

        User actedBy = userRepository.getReferenceById(me.getId());

        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.CREATED, actedBy));

        return ticketMapper.toResponse(ticket, me.getRole(), List.of());
    }

    @Transactional
    public TicketResponse assign(UserPrincipal me, Long id, AdminAssignRequest request) {
        Ticket ticket = findOrThrow(me, id);
        checkVersion(ticket.getVersion(), request.version());

        User assignee = findAssignee(me, request.assigneeId());
        String oldAssigneeId = ticket.getAssignee() != null ? ticket.getAssignee().getId().toString() : null;
        TicketStatus oldStatus = ticket.getStatus();

        ticket.assign(assignee);

        User actedBy = userRepository.getReferenceById(me.getId());
        createTicketAction(ticket, TicketActionType.ASSIGNED, actedBy, oldAssigneeId, assignee.getId().toString());

        if (oldStatus != ticket.getStatus()) {
            createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                    ticket.getStatus().name());

        }

        ticketRepository.flush();
        return toResponse(me, ticket);
    }

    public TicketResponse getById(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(me, id);
        return toResponse(me, ticket);
    }

    @Transactional
    public TicketResponse resolve(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(me, id);

        User actedBy = userRepository.getReferenceById(me.getId());
        TicketStatus oldStatus = ticket.getStatus();

        ticket.resolve();
        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();

        return toResponse(me, ticket);
    }

    @Transactional
    public TicketResponse close(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(me, id);
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.close();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return toResponse(me, ticket);
    }

    @Transactional
    public TicketResponse rejectResolve(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndReporterId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.rejectResolution();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return ticketMapper.toResponse(ticket, me.getRole(), List.of());
    }

    @Transactional
    public TicketResponse reOpen(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(me, id);
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.reOpen();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return toResponse(me, ticket);
    }

    @Transactional
    public TicketResponse changePriority(UserPrincipal me, Long id, ChangePriorityRequest request) {
        Ticket ticket = findOrThrow(me, id);
        checkVersion(ticket.getVersion(), request.version());
        TicketPriority oldValue = ticket.getPriority();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.changePriority(request.priority());

        createTicketAction(ticket, TicketActionType.PRIORITY_CHANGED, actedBy, NullChecker.nameOrNull(oldValue),
                ticket.getPriority().name());

        ticketRepository.flush();
        return toResponse(me, ticket);
    }

    @Transactional
    public TicketResponse changeCategory(UserPrincipal me, Long id, ChangeCategoryRequest request) {
        Ticket ticket = findOrThrow(me, id);
        checkVersion(ticket.getVersion(), request.version());
        TicketCategory oldValue = ticket.getCategory();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.changeCategory(request.category());

        createTicketAction(ticket, TicketActionType.CATEGORY_CHANGED, actedBy, NullChecker.nameOrNull(oldValue),
                ticket.getCategory().name());

        ticketRepository.flush();
        return toResponse(me, ticket);
    }

    public PageResponse<TicketResponse> listForCustomer(UserPrincipal me, CustomerTicketFilter filter) {
        return list(me, filter, TicketSpecification.reportedBy(me.getId()));
    }

    public PageResponse<TicketResponse> listForAgent(UserPrincipal me, AgentTicketFilter filter) {
        return list(me, filter, TicketSpecification.assignedTo(me.getId()), "reporter");
    }

    public PageResponse<TicketResponse> listForAdmin(UserPrincipal me, AdminTicketFilter filter) {
        return list(me, filter, null, "reporter", "assignee");
    }

    public PageResponse<TicketActionResponse> getTicketActions(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(me, id);
        List<TicketActionResponse> actions = ticketActionRepository.findAllByTicketId(ticket.getId()).stream()
                .map(ticketMapper::toActionRespone).toList();

        return new PageResponse<>(actions, null, false);
    }

    @Transactional
    public TicketResponse attatchTag(UserPrincipal me, Long id, Long tagId) {
        Ticket ticket = findOrThrow(me, id);
        Tag tag = tagRepository.findByIdAndDeletedAtIsNull(tagId)
                .orElseThrow(() -> new ResourceNotFoundException("Tag not found"));
        User addedBy = userRepository.getReferenceById(me.getId());
        ttRepository.save(new TicketTag(ticket, tag, addedBy));
        return toResponse(me, ticket);
    }

    private PageResponse<TicketResponse> list(UserPrincipal me, TicketFilter filter, Specification<Ticket> scope,
            String... fetch) {
        int size = filter.size() != null ? filter.size() : 20;
        CursorUtils.CursorDate cursorDate = CursorUtils.decode(filter.cursor());

        var specification = TicketSpecification.allOf(scope, TicketSpecification.matching(filter),
                TicketSpecification.before(cursorDate));

        var tickets = ticketRepository.findBy(specification, q -> {
            var query = q.sortBy(NEWS_FIRST).limit(size + 1);
            return fetch.length == 0 ? query.all() : query.project(fetch).all();
        });

        CursorUtils.CursorPage<Ticket> cursorPage = CursorUtils.buildCursorPage(tickets, size);
        List<TicketResponse> content = cursorPage.list().stream()
                .map(ticket -> ticketMapper.toResponse(ticket, true, me.getRole(), List.of()))
                .toList();

        return new PageResponse<>(content, cursorPage.cursor(), cursorPage.hasNext());

    }

    private void checkVersion(Long ticketVersion, Long requestVersion) {
        if (!Objects.equals(ticketVersion, requestVersion)) {
            throw new TicketConflictException("This ticket has been updated, refresh");
        }
    }

    private void createTicketAction(Ticket ticket, TicketActionType action, User actedBy, String oldValue,
            String newValue) {
        ticketActionRepository.save(new TicketAction(ticket, action, actedBy,
                oldValue, newValue));
    }

    private Ticket findOrThrow(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findWithUserById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
        if (ADMIN_ROLES.contains(me.getRole())) {
            return ticket;
        }

        User owner = me.getRole() == Role.CUSTOMER ? ticket.getReporter() : ticket.getAssignee();
        if (owner == null || !Objects.equals(owner.getId(), me.getId())) {
            throw new ResourceNotFoundException("Ticket not found");
        }
        return ticket;
    }

    private User lockReporter(Long id) {
        User reporter = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (!reporter.isEnabled()) {
            throw new BusinessRuleException("This user is not enabled");
        }
        if (reporter.getRole() != Role.CUSTOMER) {
            throw new BusinessRuleException("You can not create tickets to non customer users");
        }
        return reporter;
    }

    private User findAssignee(UserPrincipal me, Long id) {
        User assignee = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (!assignee.isEnabled()) {
            throw new BusinessRuleException("This user is not enabled");
        }
        if (assignee.getRole() == Role.CUSTOMER) {
            throw new BusinessRuleException("Customers can not be assigned as agents");
        }

        if (me.getRole() == Role.SUB_ADMIN
                && (assignee.getRole() == Role.ADMIN
                        || (assignee.getRole() == Role.SUB_ADMIN && !Objects.equals(assignee.getId(), me.getId())))) {
            throw new BusinessRuleException("SUB_ADMIN can not assign ADMIN or another SUB_ADMIN");
        }
        return assignee;
    }

    private TicketResponse toResponse(UserPrincipal me, Ticket ticket) {
        List<TagSummary> tags = me.getRole() == Role.CUSTOMER ? List.of()
                : ttRepository.findWithTagByTicketId(ticket.getId()).stream()
                        .map(tt -> new TagSummary(tt.getTag().getId(), tt.getTag().getName()))
                        .toList();
        return ticketMapper.toResponse(ticket, me.getRole(), tags);
    }
}

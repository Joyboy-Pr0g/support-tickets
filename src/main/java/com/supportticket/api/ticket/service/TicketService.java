package com.supportticket.api.ticket.service;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.common.request.CursorRequest;
import com.supportticket.api.common.response.PageResponse;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.common.utils.NullChecker;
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
    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final TicketActionRepository ticketActionRepository;
    private final TicketMapper ticketMapper;
    private static final Set<TicketStatus> ACTIVE_STATUSES = EnumSet.of(TicketStatus.OPEN, TicketStatus.ASSIGNED,
            TicketStatus.RESOLVED);

    @Transactional
    public CustomerTicketResponse create(UserPrincipal me, CreateTicketRequest request) {
        User reporter = lockReporter(me.getId());
        if (ticketRepository.countByReporterIdAndStatusIn(reporter.getId(), ACTIVE_STATUSES) >= 3) {
            throw new TicketLimitExceededException("You can not have more than 3 open tickets");
        }

        Ticket newTicket = new Ticket(request.title().trim(), request.description().trim(), reporter);
        Ticket ticket = ticketRepository.save(newTicket);
        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.CREATED, reporter));

        return ticketMapper.toCustomer(ticket);
    }

    @Transactional
    public AdminTicketResponse adminTicketCreate(UserPrincipal me, AdminTicketCreateRequest request) {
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

        return ticketMapper.toAdmin(ticket);
    }

    @Transactional
    public AdminTicketResponse assign(UserPrincipal me, Long id, AdminAssignRequest request) {
        Ticket ticket = findOrThrow(id);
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
        return ticketMapper.toAdmin(ticket);

    }

    public AdminTicketResponse getByIdForAdmin(Long id) {
        return ticketMapper.toAdmin(findOrThrow(id));
    }

    public AgentTicketResponse getByIdForAgent(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndAssigneeId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));

        return ticketMapper.toAgent(ticket);
    }

    public CustomerTicketResponse getByIdForCustomer(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndReporterId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));

        return ticketMapper.toCustomer(ticket);
    }

    @Transactional
    public AgentTicketResponse resolve(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndAssigneeId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));

        User actedBy = userRepository.getReferenceById(me.getId());
        TicketStatus oldStatus = ticket.getStatus();

        ticket.resolve();
        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();

        return ticketMapper.toAgent(ticket);
    }

    @Transactional
    public AdminTicketResponse adminCloseTicket(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(id);
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.close();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return ticketMapper.toAdmin(ticket);
    }

    @Transactional
    public CustomerTicketResponse customerCloseTicket(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndReporterId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
        User actedBy = userRepository.getReferenceById(me.getId());
        TicketStatus oldStatus = ticket.getStatus();
        ticket.close();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());
        ticketRepository.flush();
        return ticketMapper.toCustomer(ticket);
    }

    @Transactional
    public CustomerTicketResponse rejectResolve(UserPrincipal me, Long id) {
        Ticket ticket = ticketRepository.findByIdAndReporterId(id, me.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.rejectResolution();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return ticketMapper.toCustomer(ticket);
    }

    @Transactional
    public AdminTicketResponse reOpen(UserPrincipal me, Long id) {
        Ticket ticket = findOrThrow(id);
        TicketStatus oldStatus = ticket.getStatus();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.reOpen();

        createTicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy, oldStatus.name(),
                ticket.getStatus().name());

        ticketRepository.flush();
        return ticketMapper.toAdmin(ticket);
    }

    @Transactional
    public AdminTicketResponse changePriority(UserPrincipal me, Long id, ChangePriorityRequest request) {
        Ticket ticket = findOrThrow(id);
        checkVersion(ticket.getVersion(), request.version());
        TicketPriority oldValue = ticket.getPriority();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.changePriority(request.priority());

        createTicketAction(ticket, TicketActionType.PRIORITY_CHANGED, actedBy, NullChecker.nameOrNull(oldValue),
                ticket.getPriority().name());

        ticketRepository.flush();
        return ticketMapper.toAdmin(ticket);
    }

    @Transactional
    public AdminTicketResponse changeCategory(UserPrincipal me, Long id, ChangeCategoryRequest request) {
        Ticket ticket = findOrThrow(id);
        checkVersion(ticket.getVersion(), request.version());
        TicketCategory oldValue = ticket.getCategory();
        User actedBy = userRepository.getReferenceById(me.getId());
        ticket.changeCategory(request.category());

        createTicketAction(ticket, TicketActionType.CATEGORY_CHANGED, actedBy, NullChecker.nameOrNull(oldValue),
                ticket.getCategory().name());

        ticketRepository.flush();
        return ticketMapper.toAdmin(ticket);
    }

    public PageResponse<CustomerTicketResponse> listForCustomer(UserPrincipal me, CustomerTicketFilter filter) {
        return list(TicketSpecification.forCustomer(me.getId(), filter),
                ticket -> ticketMapper.toCustomer(ticket, false),
                filter);
    }

    public PageResponse<AgentTicketResponse> listForAgent(UserPrincipal me, AgentTicketFilter filter) {
        return list(TicketSpecification.forAgent(me.getId(), filter), ticket -> ticketMapper.toAgent(ticket, false),
                filter,
                "reporter");
    }

    public PageResponse<AdminTicketResponse> listForAdmin(AdminTicketFilter filter) {
        return list(TicketSpecification.forAdmin(filter), ticket -> ticketMapper.toAdmin(ticket, false), filter,
                "reporter",
                "assignee");
    }

    public PageResponse<TicketActionResponse> getTicketActions(Long id) {
        Ticket ticket = findOrThrow(id);
        List<TicketActionResponse> actions = ticketActionRepository.findAllByTicketId(ticket.getId()).stream()
                .map(ticketMapper::toActionRespone).toList();

        return new PageResponse<>(actions, null, false);
    }

    private <T> PageResponse<T> list(Specification<Ticket> scope, Function<Ticket, T> mapper, CursorRequest request,
            String... fetch) {
        int size = request.size() != null ? request.size() : 20;
        CursorUtils.CursorDate cursorDate = CursorUtils.decode(request.cursor());

        var specification = TicketSpecification.allOf(scope, TicketSpecification.before(cursorDate));

        var tickets = ticketRepository.findBy(specification, q -> {
            var query = q.sortBy(NEWS_FIRST).limit(size + 1);
            return fetch.length == 0 ? query.all() : query.project(fetch).all();
        });

        CursorUtils.CursorPage<Ticket> cursorPage = CursorUtils.buildCursorPage(tickets, size);
        List<T> content = cursorPage.list().stream().map(mapper).toList();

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

    private Ticket findOrThrow(Long id) {
        return ticketRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Ticket not found"));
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
}

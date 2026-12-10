package com.supportticket.api.ticket.specification;

import java.util.Objects;
import java.util.stream.Stream;

import org.springframework.data.jpa.domain.Specification;
import com.supportticket.api.common.utils.CursorUtils;
import com.supportticket.api.common.utils.LikeUtil;
import com.supportticket.api.ticket.dto.request.AdminTicketFilter;
import com.supportticket.api.ticket.dto.request.AgentTicketFilter;
import com.supportticket.api.ticket.dto.request.CustomerTicketFilter;
import com.supportticket.api.ticket.entity.Ticket;

public class TicketSpecification {

    public static Specification<Ticket> forAdmin(
            AdminTicketFilter filter) {
        return allOf(
                search(filter.search()),
                equal("status", filter.status()),
                equal("priority", filter.priority()),
                equal("category", filter.category()),
                equal("aiStatus", filter.aiStatus()),
                idEqual("reporter", filter.reporterId()),
                idEqual("assignee", filter.assigneeId()));
    }

    public static Specification<Ticket> forAgent(
            Long assigneeId,
            AgentTicketFilter filter) {
        return allOf(
                search(filter.search()),
                equal("status", filter.status()),
                equal("priority", filter.priority()),
                idEqual("assignee", assigneeId),
                equal("category", filter.category()));
    }

    public static Specification<Ticket> forCustomer(
            Long reporterId,
            CustomerTicketFilter filter) {
        return allOf(
                search(filter.search()),
                equal("status", filter.status()),
                idEqual("reporter", reporterId));
    }

    @SafeVarargs
    public static Specification<Ticket> allOf(Specification<Ticket>... specs) {
        return Stream.of(specs)
                .filter(Objects::nonNull)
                .reduce(Specification::and)
                .orElse((root, query, cb) -> cb.conjunction());
    }

    public static Specification<Ticket> before(CursorUtils.CursorDate cursorDate) {
        if (cursorDate == null) {
            return null;
        }

        return (root, query, cb) -> cb.or(
                cb.lessThan(root.get("createdAt"), cursorDate.createdAt()),
                cb.and(
                        cb.equal(root.get("createdAt"), cursorDate.createdAt()),
                        cb.lessThan(root.get("id"), cursorDate.id())));
    }

    private static Specification<Ticket> idEqual(String relation, Long id) {
        return id == null ? null : (root, query, cb) -> cb.equal(root.get(relation).get("id"), id);
    }

    private static Specification<Ticket> equal(String field, Object value) {
        return value == null ? null : (root, query, cb) -> cb.equal(root.get(field), value);
    }

    private static Specification<Ticket> search(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }

        String pattern = "%" + LikeUtil.escapeLike(search.trim().toLowerCase()) + "%";

        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("title")), pattern, '!'),
                cb.like(cb.lower(root.get("description")), pattern, '!'));
    }
}

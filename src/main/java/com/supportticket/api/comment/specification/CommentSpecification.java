package com.supportticket.api.comment.specification;

import org.springframework.data.jpa.domain.Specification;

import com.supportticket.api.comment.entity.Comment;
import com.supportticket.api.common.utils.CursorUtils;

public class CommentSpecification {

    public static Specification<Comment> paginate(
            boolean isCustomer,
            Long ticketId,
            CursorUtils.CursorDate cursorDate) {
        return (root, query, cb) -> {
            var predicates = cb.conjunction();

            predicates = cb.and(
                    predicates,
                    cb.and(
                            cb.equal(root.get("ticket").get("id"), ticketId),
                            cb.isNull(root.get("redactedAt"))));

            if (isCustomer) {
                predicates = cb.and(
                        predicates,
                        cb.isFalse(root.get("internal")));
            }

            if (cursorDate != null) {
                predicates = cb.and(
                        predicates,
                        cb.or(
                                cb.lessThan(root.get("createdAt"), cursorDate.createdAt()),
                                cb.and(
                                        cb.equal(root.get("createdAt"), cursorDate.createdAt()),
                                        cb.lessThan(root.get("id"), cursorDate.id()))));
            }

            return predicates;
        };
    }
}

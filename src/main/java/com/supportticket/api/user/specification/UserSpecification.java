package com.supportticket.api.user.specification;

import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.entity.Role;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;

public class UserSpecification {

    public static Specification<User> filter(
            String search,
            Role role,
            Boolean enabled,
            Long cursorId,
            Instant cursorCreatedAt) {
        return (root, query, cb) -> {
            var predicates = cb.conjunction();

            if (search != null && !search.isBlank()) {

                String pattern = "%" + escapeLike(search.trim().toLowerCase()) + "%";

                predicates = cb.and(
                        predicates,
                        cb.or(
                                cb.like(cb.lower(root.get("fullName")), pattern, '!'),
                                cb.like(cb.lower(root.get("email")), pattern, '!')));
            }

            if (enabled != null) {
                predicates = cb.and(
                        predicates,
                        cb.equal(root.get("enabled"), enabled));
            }

            if (role != null) {
                predicates = cb.and(
                        predicates,
                        cb.equal(root.get("role"), role));
            }

            if (cursorCreatedAt != null && cursorId != null) {
                predicates = cb.and(
                        predicates,
                        cb.or(
                                cb.lessThan(root.get("createdAt"), cursorCreatedAt),
                                cb.and(
                                        cb.equal(root.get("createdAt"), cursorCreatedAt),
                                        cb.lessThan(root.get("id"), cursorId))));
            }

            return predicates;
        };
    }

    private static  String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

}

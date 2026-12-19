package com.supportticket.api.seeder;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.supportticket.api.comment.entity.Comment;
import com.supportticket.api.comment.entity.CommentAction;
import com.supportticket.api.comment.entity.CommentHistory;
import com.supportticket.api.comment.repository.CommentHistoryRepository;
import com.supportticket.api.comment.repository.CommentRepository;
import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.ticket.repository.TicketRepository;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Profile("dev")
@Order(200)
@RequiredArgsConstructor
public class CommentSeeder implements ApplicationRunner {
    private static final String SEED_PASSWORD = "Password123!";
    private static final int SEEDED_TICKETS = 20;
    private static final int EDITED_TICKET = 5;
    private static final int DELETED_TICKET = 6;
    private static final int REDACTED_TICKET = 7;
    private static final int EDITED_NOTE_TICKET = 8;

    private final TicketRepository ticketRepository;
    private final CommentRepository commentRepository;
    private final CommentHistoryRepository commentHistoryRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    private final List<Long> redactedIds = new ArrayList<>();
    private int comments;
    private int historyRows;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (commentRepository.count() > 0) {
            log.info("Comments already exist, skipping comment seeding");
            return;
        }

        List<Ticket> tickets = ticketRepository
                .findAll(PageRequest.of(0, SEEDED_TICKETS, Sort.by("id"))).getContent();
        if (tickets.isEmpty()) {
            log.info("No tickets found, skipping comment seeding");
            return;
        }

        User moderator = userRepository.findByEmailIgnoreCase("subadmin1@example.com")
                .orElseGet(() -> userRepository.save(new User("Moderator Reem", "subadmin1@example.com",
                        passwordEncoder.encode(SEED_PASSWORD), Role.SUB_ADMIN)));

        for (int i = 0; i < tickets.size(); i++) {
            seedConversation(tickets.get(i), i, moderator);
        }

        redactedIds.forEach(commentHistoryRepository::clearOldBodyById);

        log.info("Seeded {} comments and {} history rows on {} tickets (moderator subadmin1@example.com, password: {})",
                comments, historyRows, tickets.size(), SEED_PASSWORD);
    }

    private void seedConversation(Ticket ticket, int index, User moderator) {
        User customer = ticket.getReporter();
        User agent = ticket.getAssignee();

        Comment details = comment(ticket, customer,
                "Adding more details: this started after the last app update.", false);

        if (agent == null || ticket.getStatus() == TicketStatus.OPEN) {
            comment(ticket, customer, "Is anyone looking at this? It is blocking my work.", false);
            return;
        }

        comment(ticket, agent, "Thanks for reporting this. I am looking into it now.", false);
        Comment note = comment(ticket, agent,
                "Internal: reproduced on staging. Possibly related to last week's release.", true);
        comment(ticket, customer, "Thank you, let me know if you need anything else from me.", false);

        if (index == EDITED_TICKET) {
            edit(details, customer, "Adding more details: this started after the 2.3 update on Monday.");
        }
        if (index == DELETED_TICKET) {
            Comment wrong = comment(ticket, customer, "Sorry, this message was meant for another ticket.", false);
            delete(wrong, customer);
        }
        if (index == REDACTED_TICKET) {
            Comment leaked = comment(ticket, customer,
                    "Here is my card so you can check the charge: 4111 1111 1111 1111", false);
            edit(leaked, customer, "Here is my card so you can check the charge: 4111 1111 1111 1111, exp 12/28");
            redact(leaked, moderator);
        }
        if (index == EDITED_NOTE_TICKET) {
            edit(note, agent, "Internal: reproduced on staging. Caused by the cache change in release 2.3.");
        }

        if (ticket.getStatus() == TicketStatus.ASSIGNED) {
            return;
        }

        comment(ticket, agent, "This should be fixed now. Please check and confirm.", false);

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            comment(ticket, customer, "Confirmed, everything works again. Thanks!", false);
        }
    }

    private Comment comment(Ticket ticket, User author, String body, boolean internal) {
        comments++;
        return commentRepository.save(new Comment(ticket, author, body, internal));
    }

    private void edit(Comment comment, User by, String newBody) {
        String oldBody = comment.getBody();
        comment.edit(newBody, now());
        history(comment, CommentAction.EDITED, oldBody, by);
    }

    private void delete(Comment comment, User by) {
        String oldBody = comment.getBody();
        comment.delete(now());
        history(comment, CommentAction.DELETED, oldBody, by);
    }

    private void redact(Comment comment, User moderator) {
        comment.redact(now());
        history(comment, CommentAction.REDACTED, null, moderator);
        redactedIds.add(comment.getId());
    }

    private void history(Comment comment, CommentAction action, String oldBody, User actedBy) {
        historyRows++;
        commentHistoryRepository.save(new CommentHistory(comment, action, oldBody, actedBy));
    }

    private Instant now() {
        return Instant.now(clock);
    }
}

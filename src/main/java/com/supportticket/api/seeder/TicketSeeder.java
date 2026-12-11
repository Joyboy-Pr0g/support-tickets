package com.supportticket.api.seeder;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.supportticket.api.ticket.entity.Ticket;
import com.supportticket.api.ticket.entity.TicketAction;
import com.supportticket.api.ticket.entity.TicketActionType;
import com.supportticket.api.ticket.entity.TicketCategory;
import com.supportticket.api.ticket.entity.TicketPriority;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.ticket.repository.TicketActionRepository;
import com.supportticket.api.ticket.repository.TicketRepository;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Profile("dev")
@Order(100)
@RequiredArgsConstructor
public class TicketSeeder implements ApplicationRunner {
    private static final String SEED_PASSWORD = "Password123!";
    private static final List<TicketStatus> STATUS_ROUNDS = List.of(
            TicketStatus.OPEN, TicketStatus.ASSIGNED, TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final TicketActionRepository ticketActionRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (ticketRepository.count() > 0) {
            log.info("Tickets already exist, skipping ticket seeding");
            return;
        }

        String passwordHash = passwordEncoder.encode(SEED_PASSWORD);

        List<User> reporters = List.of(
                findOrCreate("Sara Ahmed", "customer1@example.com", passwordHash, Role.CUSTOMER),
                findOrCreate("Omar Khalid", "customer2@example.com", passwordHash, Role.CUSTOMER),
                findOrCreate("Lina Hassan", "customer3@example.com", passwordHash, Role.CUSTOMER),
                findOrCreate("Yousef Ali", "customer4@example.com", passwordHash, Role.CUSTOMER),
                findOrCreate("Mona Saleh", "customer5@example.com", passwordHash, Role.CUSTOMER));

        List<User> agents = List.of(
                findOrCreate("Agent Fahad", "agent1@example.com", passwordHash, Role.AGENT),
                findOrCreate("Agent Noura", "agent2@example.com", passwordHash, Role.AGENT),
                findOrCreate("Agent Tariq", "agent3@example.com", passwordHash, Role.AGENT));

        List<SeedTicket> seeds = seedTickets();
        for (int i = 0; i < seeds.size(); i++) {
            User reporter = reporters.get(i % reporters.size());
            User agent = agents.get(i % agents.size());
            TicketStatus target = STATUS_ROUNDS.get(i / reporters.size() % STATUS_ROUNDS.size());
            createTicket(seeds.get(i), reporter, agent, target);
        }

        log.info("Seeded {} tickets for {} reporters and {} agents (password: {})",
                seeds.size(), reporters.size(), agents.size(), SEED_PASSWORD);
    }

    private void createTicket(SeedTicket seed, User reporter, User agent, TicketStatus target) {
        Ticket ticket = target == TicketStatus.OPEN
                ? new Ticket(seed.title(), seed.description(), reporter)
                : new Ticket(seed.title(), seed.description(), seed.priority(), seed.category(), reporter);
        ticket = ticketRepository.save(ticket);
        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.CREATED, reporter));

        if (target == TicketStatus.OPEN) {
            return;
        }

        ticket.assign(agent);
        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.ASSIGNED, agent,
                null, agent.getId().toString()));
        logStatus(ticket, agent, TicketStatus.OPEN);

        if (target == TicketStatus.ASSIGNED) {
            return;
        }

        ticket.resolve();
        logStatus(ticket, agent, TicketStatus.ASSIGNED);

        if (target == TicketStatus.RESOLVED) {
            return;
        }

        ticket.close();
        logStatus(ticket, reporter, TicketStatus.RESOLVED);
    }

    private void logStatus(Ticket ticket, User actedBy, TicketStatus oldStatus) {
        ticketActionRepository.save(new TicketAction(ticket, TicketActionType.STATUS_CHANGED, actedBy,
                oldStatus.name(), ticket.getStatus().name()));
    }

    private User findOrCreate(String fullName, String email, String passwordHash, Role role) {
        return userRepository.findByEmailIgnoreCase(email)
                .orElseGet(() -> userRepository.save(new User(fullName, email, passwordHash, role)));
    }

    private List<SeedTicket> seedTickets() {
        return List.of(
                new SeedTicket("Cannot log in to my account",
                        "I get an 'invalid credentials' error even after resetting my password.",
                        TicketPriority.HIGH, TicketCategory.ACCOUNT),
                new SeedTicket("Charged twice for monthly plan",
                        "My card was charged twice this month for the same subscription.",
                        TicketPriority.HIGH, TicketCategory.BILLING),
                new SeedTicket("Dashboard loads very slowly",
                        "The dashboard takes more than 30 seconds to load every morning.",
                        TicketPriority.MEDIUM, TicketCategory.TECHNICAL),
                new SeedTicket("Export to CSV is missing columns",
                        "The exported CSV file does not include the date and status columns.",
                        TicketPriority.MEDIUM, TicketCategory.BUG),
                new SeedTicket("Add dark mode",
                        "It would be great to have a dark theme for the web app.",
                        TicketPriority.LOW, TicketCategory.FEATURE_REQUEST),
                new SeedTicket("Update billing address",
                        "I moved and need to update the billing address on my invoices.",
                        TicketPriority.LOW, TicketCategory.BILLING),
                new SeedTicket("Two-factor codes not arriving",
                        "SMS codes for two-factor authentication never reach my phone.",
                        TicketPriority.CRITICAL, TicketCategory.ACCOUNT),
                new SeedTicket("App crashes on file upload",
                        "Uploading a PDF larger than 5 MB crashes the mobile app.",
                        TicketPriority.HIGH, TicketCategory.BUG),
                new SeedTicket("API returns 500 on search",
                        "Searching with special characters returns an internal server error.",
                        TicketPriority.HIGH, TicketCategory.TECHNICAL),
                new SeedTicket("Request invoice for last quarter",
                        "Please send me the invoices for July through September.",
                        TicketPriority.LOW, TicketCategory.BILLING),
                new SeedTicket("Change account email",
                        "I want to change the email address linked to my account.",
                        TicketPriority.MEDIUM, TicketCategory.ACCOUNT),
                new SeedTicket("Notifications sent twice",
                        "I receive every email notification two times.",
                        TicketPriority.LOW, TicketCategory.BUG),
                new SeedTicket("Integrate with Slack",
                        "Could you add a Slack integration for new ticket alerts?",
                        TicketPriority.LOW, TicketCategory.FEATURE_REQUEST),
                new SeedTicket("Service outage this morning",
                        "The whole service was unreachable between 8 and 9 AM.",
                        TicketPriority.CRITICAL, TicketCategory.TECHNICAL),
                new SeedTicket("Refund for cancelled order",
                        "I cancelled my order within 14 days and have not received a refund.",
                        TicketPriority.MEDIUM, TicketCategory.BILLING),
                new SeedTicket("Password reset link expired",
                        "The reset link says it has expired as soon as I open it.",
                        TicketPriority.MEDIUM, TicketCategory.ACCOUNT),
                new SeedTicket("Wrong timezone in reports",
                        "Reports show times in UTC instead of my configured timezone.",
                        TicketPriority.MEDIUM, TicketCategory.BUG),
                new SeedTicket("Question about data retention",
                        "How long do you keep closed tickets and attachments?",
                        TicketPriority.LOW, TicketCategory.OTHER),
                new SeedTicket("Bulk edit for tickets",
                        "Please allow changing the status of many tickets at once.",
                        TicketPriority.LOW, TicketCategory.FEATURE_REQUEST),
                new SeedTicket("Webhook deliveries failing",
                        "Our webhook endpoint stopped receiving events since yesterday.",
                        TicketPriority.HIGH, TicketCategory.TECHNICAL));
    }

    private record SeedTicket(String title, String description, TicketPriority priority,
            TicketCategory category) {
    }
}

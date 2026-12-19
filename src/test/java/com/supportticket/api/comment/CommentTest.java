package com.supportticket.api.comment;

import com.supportticket.api.comment.dto.request.EditCommentRequest;
import com.supportticket.api.comment.repository.CommentRepository;
import com.supportticket.api.comment.service.CommentService;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
@Import(CommentTest.ClockConfig.class)
class CommentTest {

    private static final String JWT_SECRET = Base64.getEncoder()
            .encodeToString("test-only-secret-that-is-long-enough!!".getBytes(StandardCharsets.UTF_8));

    private static final String COMMENTS = "/api/tickets/{ticketId}/comments";
    private static final String COMMENT = COMMENTS + "/{id}";
    private static final String REDACT = COMMENT + "/redact";
    private static final String HISTORY = COMMENT + "/history";
    private static final long MISSING_ID = 999_999_999L;
    private static final int PAGE_SIZE = 20;
    private static final Duration WINDOW = Duration.ofMinutes(5);

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> 5);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("app.jwt.secret", () -> JWT_SECRET);
        registry.add("app.admin.email", () -> "");
        registry.add("app.admin.password", () -> "");
    }

    static final class MutableClock extends Clock {
        private volatile Instant fixed;

        void set(Instant instant) {
            this.fixed = instant;
        }

        void reset() {
            this.fixed = null;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            Instant current = fixed;
            return current == null ? Instant.now() : current;
        }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JsonMapper jsonMapper;
    @Autowired
    UserRepository userRepository;
    @Autowired
    JwtService jwtService;
    @Autowired
    JdbcTemplate jdbcTemplate;
    @Autowired
    EntityManagerFactory entityManagerFactory;
    @Autowired
    MutableClock clock;
    @Autowired
    CommentService commentService;
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    PlatformTransactionManager transactionManager;

    private User admin;
    private User subAdmin;
    private User agent;
    private User otherAgent;
    private User customer;
    private User otherCustomer;

    @BeforeEach
    void setUp() {
        clock.reset();
        jdbcTemplate.execute(
                "TRUNCATE comment_history, comments, ticket_actions, tickets, refresh_tokens, users CASCADE");
        admin = save("Main Admin", "admin@example.com", Role.ADMIN);
        subAdmin = save("Sub Admin", "sub@example.com", Role.SUB_ADMIN);
        agent = save("Support Agent", "agent@example.com", Role.AGENT);
        otherAgent = save("Other Agent", "other-agent@example.com", Role.AGENT);
        customer = save("Regular Customer", "customer@example.com", Role.CUSTOMER);
        otherCustomer = save("Other Customer", "other-customer@example.com", Role.CUSTOMER);
    }

    private User save(String name, String email, Role role) {
        return userRepository.saveAndFlush(new User(name, email, "hash", role));
    }

    private User actor(Role role) {
        return switch (role) {
            case ADMIN -> admin;
            case SUB_ADMIN -> subAdmin;
            case AGENT -> agent;
            case CUSTOMER -> customer;
        };
    }

    private ResultActions send(MockHttpServletRequestBuilder builder, User as) throws Exception {
        return mockMvc.perform(builder.header("Authorization",
                "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(as))));
    }

    private ResultActions send(MockHttpServletRequestBuilder builder, User as, Object body) throws Exception {
        String content = body instanceof String raw ? raw : jsonMapper.writeValueAsString(body);
        return send(builder.contentType(MediaType.APPLICATION_JSON).content(content), as);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return jsonMapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ObjectNode withoutInstance(ResultActions result) throws Exception {
        ObjectNode node = (ObjectNode) body(result);
        node.remove("instance");
        return node;
    }

    private long ticket(User reporter, User assignee, TicketStatus status) {
        return jdbcTemplate.queryForObject("""
                insert into tickets (title, description, reporter_id, assignee_id, status, ai_status)
                values ('Login fails', 'Details', ?, ?, ?, 'PENDING')
                returning id
                """, Long.class, reporter.getId(), assignee == null ? null : assignee.getId(), status.name());
    }

    private long assignedTicket() {
        return ticket(customer, agent, TicketStatus.ASSIGNED);
    }

    private void setStatus(long ticketId, TicketStatus status) {
        jdbcTemplate.update("update tickets set status = ? where id = ?", status.name(), ticketId);
    }

    private long version(long ticketId) {
        return jdbcTemplate.queryForObject("select version from tickets where id = ?", Long.class, ticketId);
    }

    private void reassign(long ticketId, User to) throws Exception {
        send(patch("/api/tickets/{id}/assign", ticketId), admin,
                Map.of("assigneeId", to.getId(), "version", version(ticketId)))
                .andExpect(status().isOk());
    }

    private long insertComment(long ticketId, User author, String body, boolean internal, Instant createdAt) {
        return jdbcTemplate.queryForObject("""
                insert into comments (ticket_id, author_id, body, internal, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class, ticketId, author.getId(), body, internal,
                Timestamp.from(createdAt), Timestamp.from(createdAt));
    }

    private long insertComment(long ticketId, User author, boolean internal) {
        return insertComment(ticketId, author, internal ? "Internal note" : "Public reply", internal, Instant.now());
    }

    private static Map<String, Object> request(String body, Boolean internal) {
        Map<String, Object> request = new HashMap<>();
        request.put("body", body);
        if (internal != null) {
            request.put("internal", internal);
        }
        return request;
    }

    private ResultActions create(long ticketId, User as, String body, Boolean internal) throws Exception {
        return send(post(COMMENTS, ticketId), as, request(body, internal));
    }

    private ResultActions create(long ticketId, User as, String body) throws Exception {
        return create(ticketId, as, body, null);
    }

    private long createComment(long ticketId, User as, String body) throws Exception {
        return body(create(ticketId, as, body).andExpect(status().isCreated())).get("id").asLong();
    }

    private long commentVersion(long id) {
        List<Long> versions = jdbcTemplate.queryForList("select version from comments where id = ?", Long.class, id);
        return versions.isEmpty() ? 0L : versions.get(0);
    }

    private ResultActions edit(long ticketId, long id, User as, String body, long version) throws Exception {
        return send(patch(COMMENT, ticketId, id), as, Map.of("body", body, "version", version));
    }

    private ResultActions edit(long ticketId, long id, User as, String body) throws Exception {
        return edit(ticketId, id, as, body, commentVersion(id));
    }

    private ResultActions remove(long ticketId, long id, User as) throws Exception {
        return send(delete(COMMENT, ticketId, id), as);
    }

    private ResultActions redact(long ticketId, long id, User as) throws Exception {
        return send(patch(REDACT, ticketId, id), as);
    }

    private ResultActions history(long ticketId, long id, User as) throws Exception {
        return send(get(HISTORY, ticketId, id), as);
    }

    private ResultActions list(long ticketId, User as, String... params) throws Exception {
        MockHttpServletRequestBuilder builder = get(COMMENTS, ticketId);
        for (int i = 0; i < params.length; i += 2) {
            builder.param(params[i], params[i + 1]);
        }
        return send(builder, as);
    }

    private List<Long> ids(ResultActions result) throws Exception {
        List<Long> ids = new ArrayList<>();
        body(result.andExpect(status().isOk())).get("content").forEach(node -> ids.add(node.get("id").asLong()));
        return ids;
    }

    private Map<String, Object> commentRow(long id) {
        return jdbcTemplate.queryForMap(
                "select body, internal, deleted_at, redacted_at, created_at from comments where id = ?", id);
    }

    private long commentCount() {
        return jdbcTemplate.queryForObject("select count(*) from comments", Long.class);
    }

    private List<Map<String, Object>> historyRows(long commentId) {
        return jdbcTemplate.queryForList(
                "select action, old_body, acted_by from comment_history where comment_id = ? order by id",
                commentId);
    }

    private Instant createdAt(long commentId) {
        return jdbcTemplate.queryForObject("select created_at from comments where id = ?", Timestamp.class,
                commentId).toInstant();
    }

    private void moveClockAfterWindow(long commentId) {
        clock.set(createdAt(commentId).plus(WINDOW).plusSeconds(1));
    }

    @Nested
    class WriteRules {

        @ParameterizedTest(name = "{0} on {1} -> {2}")
        @CsvSource({
                "CUSTOMER, OPEN, 201",
                "CUSTOMER, ASSIGNED, 201",
                "CUSTOMER, RESOLVED, 400",
                "CUSTOMER, CLOSED, 400",
                "AGENT, ASSIGNED, 201",
                "AGENT, RESOLVED, 201",
                "AGENT, CLOSED, 400",
                "ADMIN, OPEN, 400",
                "ADMIN, ASSIGNED, 201",
                "ADMIN, RESOLVED, 201",
                "ADMIN, CLOSED, 400",
                "SUB_ADMIN, OPEN, 400",
                "SUB_ADMIN, ASSIGNED, 201",
                "SUB_ADMIN, RESOLVED, 201",
                "SUB_ADMIN, CLOSED, 400"
        })
        void writeMatrix(Role role, TicketStatus status, int expected) throws Exception {
            long ticketId = ticket(customer, status == TicketStatus.OPEN ? null : agent, status);

            create(ticketId, actor(role), "Hello").andExpect(status().is(expected));

            assertThat(commentCount()).isEqualTo(expected == 201 ? 1 : 0);
        }

        @Test
        void createdCommentHasLocationAndAuthor() throws Exception {
            long ticketId = assignedTicket();

            JsonNode created = body(create(ticketId, customer, "Hello").andExpect(status().isCreated())
                    .andExpect(header().exists("Location")));

            assertThat(created.get("body").asString()).isEqualTo("Hello");
            assertThat(created.get("author").get("id").asLong()).isEqualTo(customer.getId());
            assertThat(created.get("author").get("fullName").asString()).isEqualTo("Regular Customer");
        }

        @Test
        void agentCannotWriteOnOpenTicketItIsNotAssignedTo() throws Exception {
            long ticketId = ticket(customer, null, TicketStatus.OPEN);

            create(ticketId, agent, "Hello").andExpect(status().isNotFound());
            assertThat(commentCount()).isZero();
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "OPEN", "ASSIGNED", "RESOLVED" })
        void nonReporterCustomerGets404LikeMissingTicket(TicketStatus status) throws Exception {
            long ticketId = ticket(customer, status == TicketStatus.OPEN ? null : agent, status);

            ObjectNode denied = withoutInstance(create(ticketId, otherCustomer, "Hello")
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(create(MISSING_ID, otherCustomer, "Hello")
                    .andExpect(status().isNotFound()));

            assertThat(denied).isEqualTo(missing);
            assertThat(commentCount()).isZero();
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "ASSIGNED", "RESOLVED" })
        void nonAssigneeAgentGets404LikeMissingTicket(TicketStatus status) throws Exception {
            long ticketId = ticket(customer, agent, status);

            ObjectNode denied = withoutInstance(create(ticketId, otherAgent, "Hello")
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(create(MISSING_ID, otherAgent, "Hello")
                    .andExpect(status().isNotFound()));

            assertThat(denied).isEqualTo(missing);
            assertThat(commentCount()).isZero();
        }
    }

    @Nested
    class InternalNotes {

        @Test
        void customerAskingForInternalIsStoredAsPublic() throws Exception {
            long ticketId = assignedTicket();

            JsonNode created = body(create(ticketId, customer, "Hello", true).andExpect(status().isCreated()));

            assertThat(created.get("internal").asBoolean()).isFalse();
            assertThat(commentRow(created.get("id").asLong()).get("internal")).isEqualTo(false);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void staffCanWriteInternalNotes(Role role) throws Exception {
            long ticketId = assignedTicket();

            JsonNode created = body(create(ticketId, actor(role), "Note", true).andExpect(status().isCreated()));

            assertThat(commentRow(created.get("id").asLong()).get("internal")).isEqualTo(true);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void staffCommentWithoutInternalFlagIsPublic(Role role) throws Exception {
            long ticketId = assignedTicket();

            JsonNode created = body(create(ticketId, actor(role), "Reply").andExpect(status().isCreated()));

            assertThat(commentRow(created.get("id").asLong()).get("internal")).isEqualTo(false);
        }

        @Test
        void editingCannotChangeTheInternalFlag() throws Exception {
            long ticketId = assignedTicket();
            long publicId = createComment(ticketId, agent, "Reply");
            long internalId = body(create(ticketId, agent, "Note", true).andExpect(status().isCreated()))
                    .get("id").asLong();

            send(patch(COMMENT, ticketId, publicId), agent, request("Reply edited", true));
            send(patch(COMMENT, ticketId, internalId), agent, request("Note edited", false));

            assertThat(commentRow(publicId).get("internal")).isEqualTo(false);
            assertThat(commentRow(internalId).get("internal")).isEqualTo(true);
        }

        @Test
        void customerListNeverContainsInternalNotes() throws Exception {
            long ticketId = assignedTicket();
            long reply = insertComment(ticketId, agent, false);
            long note = insertComment(ticketId, agent, true);
            long adminNote = insertComment(ticketId, admin, true);
            long own = insertComment(ticketId, customer, false);

            assertThat(ids(list(ticketId, customer))).containsExactlyInAnyOrder(reply, own);
            assertThat(ids(list(ticketId, agent))).containsExactlyInAnyOrder(reply, note, adminNote, own);
            assertThat(ids(list(ticketId, admin))).containsExactlyInAnyOrder(reply, note, adminNote, own);
            assertThat(ids(list(ticketId, subAdmin))).containsExactlyInAnyOrder(reply, note, adminNote, own);
        }

        @Test
        void customerListSkipsInternalNotesAcrossPages() throws Exception {
            long ticketId = assignedTicket();
            Instant t = Instant.parse("2026-01-01T10:00:00Z");
            List<Long> visible = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                boolean internal = i % 2 == 0;
                long id = insertComment(ticketId, agent, "c" + i, internal, t.plusSeconds(i));
                if (!internal) {
                    visible.add(id);
                }
            }

            List<Long> seen = walk(ticketId, customer);

            assertThat(seen).containsExactlyInAnyOrderElementsOf(visible);
        }

        @Test
        void internalNoteIdBehavesLikeMissingCommentForCustomerOnEveryEndpoint() throws Exception {
            long ticketId = assignedTicket();
            long note = insertComment(ticketId, agent, true);

            assertSameAsMissing(ticketId, note, (t, id) -> edit(t, id, customer, "Changed"));
            assertSameAsMissing(ticketId, note, (t, id) -> remove(t, id, customer));

            Map<String, Object> row = commentRow(note);
            assertThat(row.get("body")).isEqualTo("Internal note");
            assertThat(row.get("deleted_at")).isNull();
        }
    }

    private interface Call {
        ResultActions apply(long ticketId, long id) throws Exception;
    }

    private void assertSameAsMissing(long ticketId, long id, Call call) throws Exception {
        ObjectNode hidden = withoutInstance(call.apply(ticketId, id).andExpect(status().isNotFound()));
        ObjectNode missing = withoutInstance(call.apply(ticketId, MISSING_ID).andExpect(status().isNotFound()));
        assertThat(hidden).isEqualTo(missing);
    }

    private void assertSameAsMissingTicket(long ticketId, long id, Call call) throws Exception {
        ObjectNode hidden = withoutInstance(call.apply(ticketId, id).andExpect(status().isNotFound()));
        ObjectNode missing = withoutInstance(call.apply(MISSING_ID, id).andExpect(status().isNotFound()));
        assertThat(hidden).isEqualTo(missing);
    }

    @Nested
    class ReadRules {

        @Test
        void reporterReadsPublicCommentsOfOwnTicket() throws Exception {
            long ticketId = assignedTicket();
            long reply = insertComment(ticketId, agent, false);

            assertThat(ids(list(ticketId, customer))).containsExactly(reply);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void staffReadsInternalNotes(Role role) throws Exception {
            long ticketId = assignedTicket();
            long note = insertComment(ticketId, agent, true);

            list(ticketId, actor(role)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].id").value(note))
                    .andExpect(jsonPath("$.content[0].internal").value(true));
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "CUSTOMER" })
        void onlyAdminsCanReadHistory(Role role) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, actor(role), "Mine");

            history(ticketId, id, actor(role)).andExpect(status().isForbidden());
            history(ticketId, id, admin).andExpect(status().isOk());
            history(ticketId, id, subAdmin).andExpect(status().isOk());
        }

        @Test
        void adminsReadCommentsOnAnyTicket() throws Exception {
            long ticketId = ticket(otherCustomer, otherAgent, TicketStatus.ASSIGNED);
            long reply = insertComment(ticketId, otherAgent, false);

            assertThat(ids(list(ticketId, admin))).containsExactly(reply);
            assertThat(ids(list(ticketId, subAdmin))).containsExactly(reply);
        }

        @Test
        void otherCustomerGets404LikeMissingTicket() throws Exception {
            long ticketId = assignedTicket();
            long reply = insertComment(ticketId, agent, false);

            assertSameAsMissingTicket(ticketId, reply, (t, id) -> list(t, otherCustomer));
        }

        @Test
        void otherAgentGets404LikeMissingTicket() throws Exception {
            long ticketId = assignedTicket();
            long reply = insertComment(ticketId, agent, false);

            assertSameAsMissingTicket(ticketId, reply, (t, id) -> list(t, otherAgent));
        }

        @Test
        void previousAgentLosesAllAccessAfterReassignment() throws Exception {
            long ticketId = assignedTicket();
            long own = createComment(ticketId, agent, "Before reassignment");
            long ownSecond = createComment(ticketId, agent, "Second");

            reassign(ticketId, otherAgent);

            assertSameAsMissingTicket(ticketId, own, (t, id) -> list(t, agent));
            assertSameAsMissingTicket(ticketId, own, (t, id) -> create(t, agent, "After"));
            assertSameAsMissingTicket(ticketId, own, (t, id) -> edit(t, id, agent, "Changed"));
            assertSameAsMissingTicket(ticketId, ownSecond, (t, id) -> remove(t, id, agent));

            assertThat(commentRow(own).get("body")).isEqualTo("Before reassignment");
            assertThat(commentRow(ownSecond).get("deleted_at")).isNull();
            assertThat(commentCount()).isEqualTo(2);
            assertThat(ids(list(ticketId, otherAgent))).containsExactlyInAnyOrder(own, ownSecond);
        }

        @Test
        void commentIdFromAnotherTicketIs404() throws Exception {
            long ticketA = assignedTicket();
            long ticketB = assignedTicket();
            long onA = createComment(ticketA, agent, "On ticket A");

            assertSameAsMissing(ticketB, onA, (t, id) -> edit(t, id, agent, "Changed"));
            assertSameAsMissing(ticketB, onA, (t, id) -> remove(t, id, agent));

            Map<String, Object> row = commentRow(onA);
            assertThat(row.get("body")).isEqualTo("On ticket A");
            assertThat(row.get("deleted_at")).isNull();
            assertThat(row.get("redacted_at")).isNull();
            assertThat(historyRows(onA)).isEmpty();
        }

        @Test
        void redactThroughAnotherTicketIs404AndChangesNothing() throws Exception {
            long ticketA = assignedTicket();
            long ticketB = assignedTicket();
            long onA = createComment(ticketA, agent, "Secret on A");
            edit(ticketA, onA, agent, "Edited on A").andExpect(status().isOk());

            assertSameAsMissing(ticketB, onA, (t, id) -> redact(t, id, admin));

            Map<String, Object> row = commentRow(onA);
            assertThat(row.get("body")).isEqualTo("Edited on A");
            assertThat(row.get("redacted_at")).isNull();
            assertThat(historyRows(onA)).extracting(r -> r.get("old_body")).containsExactly("Secret on A");
        }

        @Test
        void historyThroughAnotherTicketIs404() throws Exception {
            long ticketA = assignedTicket();
            long ticketB = assignedTicket();
            long onA = createComment(ticketA, agent, "Secret on A");
            edit(ticketA, onA, agent, "Edited on A").andExpect(status().isOk());

            assertSameAsMissing(ticketB, onA, (t, id) -> history(t, id, admin));

            history(ticketA, onA, admin).andExpect(status().isOk());
        }
    }

    @Nested
    class Edit {

        @Test
        void authorEditsWithinWindowAndHistoryKeepsPreviousBody() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            clock.set(createdAt(id).plus(WINDOW).minusSeconds(1));

            edit(ticketId, id, customer, "Second").andExpect(status().isOk())
                    .andExpect(jsonPath("$.body").value("Second"));
            edit(ticketId, id, customer, "Third").andExpect(status().isOk());

            assertThat(commentRow(id).get("body")).isEqualTo("Third");
            List<Map<String, Object>> rows = historyRows(id);
            assertThat(rows).hasSize(2);
            assertThat(rows.get(0).get("action")).isEqualTo("EDITED");
            assertThat(rows.get(0).get("old_body")).isEqualTo("First");
            assertThat(rows.get(1).get("action")).isEqualTo("EDITED");
            assertThat(rows.get(1).get("old_body")).isEqualTo("Second");
            assertThat(((Number) rows.get(1).get("acted_by")).longValue()).isEqualTo(customer.getId());
        }

        @Test
        void editAfterFiveMinutesIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            moveClockAfterWindow(id);

            edit(ticketId, id, customer, "Second").andExpect(status().isBadRequest());

            assertThat(commentRow(id).get("body")).isEqualTo("First");
            assertThat(historyRows(id)).isEmpty();
        }

        @Test
        void editExactlyAtFiveMinutesIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            clock.set(createdAt(id).plus(WINDOW));

            edit(ticketId, id, customer, "Second").andExpect(status().isBadRequest());
            assertThat(commentRow(id).get("body")).isEqualTo("First");
        }

        @Test
        void sameBodyIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");

            edit(ticketId, id, customer, "First").andExpect(status().isBadRequest());
            edit(ticketId, id, customer, "  First  ").andExpect(status().isBadRequest());

            assertThat(historyRows(id)).isEmpty();
        }

        @Test
        void editedBodyIsTrimmed() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");

            edit(ticketId, id, customer, "  Second  ").andExpect(status().isOk());

            assertThat(commentRow(id).get("body")).isEqualTo("Second");
        }

        @Test
        void editOnDeletedCommentIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            remove(ticketId, id, customer).andExpect(status().isOk());

            edit(ticketId, id, customer, "Second").andExpect(status().isBadRequest());
            assertThat(historyRows(id)).extracting(r -> r.get("action")).containsExactly("DELETED");
        }

        @Test
        void editOnRedactedCommentIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            redact(ticketId, id, admin).andExpect(status().is2xxSuccessful());

            edit(ticketId, id, customer, "Second").andExpect(status().isBadRequest());
            assertThat(commentRow(id).get("body")).isEqualTo("");
        }

        @Test
        void editOnClosedTicketIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            setStatus(ticketId, TicketStatus.CLOSED);

            edit(ticketId, id, customer, "Second").andExpect(status().isBadRequest());
            assertThat(commentRow(id).get("body")).isEqualTo("First");
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void nobodyButTheAuthorCanEdit(Role role) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");

            edit(ticketId, id, actor(role), "Hijacked").andExpect(status().is4xxClientError());

            assertThat(commentRow(id).get("body")).isEqualTo("First");
            assertThat(historyRows(id)).isEmpty();
        }

        @Test
        void customerCannotEditStaffComment() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, agent, "Reply");

            edit(ticketId, id, customer, "Hijacked").andExpect(status().is4xxClientError());
            assertThat(commentRow(id).get("body")).isEqualTo("Reply");
        }
    }

    @Nested
    class AuthorDelete {

        @Test
        void authorDeletesWithinWindowAndHistoryKeepsBody() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Oops");

            remove(ticketId, id, customer).andExpect(status().isOk());

            assertThat(commentRow(id).get("deleted_at")).isNotNull();
            List<Map<String, Object>> rows = historyRows(id);
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).get("action")).isEqualTo("DELETED");
            assertThat(rows.get(0).get("old_body")).isEqualTo("Oops");
            assertThat(((Number) rows.get(0).get("acted_by")).longValue()).isEqualTo(customer.getId());
        }

        @Test
        void deletingTwiceIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Oops");
            remove(ticketId, id, customer).andExpect(status().isOk());

            remove(ticketId, id, customer).andExpect(status().isBadRequest());

            assertThat(historyRows(id)).hasSize(1);
        }

        @Test
        void deleteAfterFiveMinutesIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Oops");
            moveClockAfterWindow(id);

            remove(ticketId, id, customer).andExpect(status().isBadRequest());

            assertThat(commentRow(id).get("deleted_at")).isNull();
            assertThat(historyRows(id)).isEmpty();
        }

        @Test
        void deleteOnClosedTicketIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Oops");
            setStatus(ticketId, TicketStatus.CLOSED);

            remove(ticketId, id, customer).andExpect(status().isBadRequest());
            assertThat(commentRow(id).get("deleted_at")).isNull();
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void nobodyButTheAuthorCanDelete(Role role) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Mine");

            remove(ticketId, id, actor(role)).andExpect(status().is4xxClientError());

            assertThat(commentRow(id).get("deleted_at")).isNull();
            assertThat(historyRows(id)).isEmpty();
        }
    }

    @Nested
    class Redaction {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void adminsRedactAnyTimeAndHistoryHasNoBody(Role role) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "My password is hunter2");
            clock.set(Instant.now().plus(Duration.ofDays(30)));

            redact(ticketId, id, actor(role)).andExpect(status().is2xxSuccessful());

            Map<String, Object> row = commentRow(id);
            assertThat(row.get("body")).isEqualTo("");
            assertThat(row.get("redacted_at")).isNotNull();
            assertThat(row.get("deleted_at")).isNotNull();
            List<Map<String, Object>> rows = historyRows(id);
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).get("action")).isEqualTo("REDACTED");
            assertThat(rows.get(0).get("old_body")).isNull();
            assertThat(((Number) rows.get(0).get("acted_by")).longValue()).isEqualTo(actor(role).getId());
        }

        @Test
        void redactingAnAuthorDeletedCommentKeepsDeletedAt() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Secret");
            remove(ticketId, id, customer).andExpect(status().isOk());
            Object deletedAt = commentRow(id).get("deleted_at");

            redact(ticketId, id, admin).andExpect(status().is2xxSuccessful());

            Map<String, Object> row = commentRow(id);
            assertThat(row.get("deleted_at")).isEqualTo(deletedAt);
            assertThat(row.get("redacted_at")).isNotNull();
            assertThat(historyRows(id)).extracting(r -> r.get("action")).containsExactly("DELETED", "REDACTED");
            assertThat(historyRows(id)).allSatisfy(r -> assertThat(r.get("old_body")).isNull());
        }

        @Test
        void redactingTwiceIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "Secret");
            redact(ticketId, id, admin).andExpect(status().is2xxSuccessful());

            redact(ticketId, id, subAdmin).andExpect(status().isBadRequest());

            assertThat(historyRows(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "CUSTOMER" })
        void onlyAdminsCanRedact(Role role) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, actor(role), "Mine");

            redact(ticketId, id, actor(role)).andExpect(status().is4xxClientError());

            assertThat(commentRow(id).get("redacted_at")).isNull();
            assertThat(historyRows(id)).isEmpty();
        }

        @Test
        void redactionLeavesNoTraceOfAnyVersion() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "card 4111-1111-1111-1111");
            edit(ticketId, id, customer, "card 4111-1111-1111-1112 corrected").andExpect(status().isOk());

            redact(ticketId, id, admin).andExpect(status().is2xxSuccessful());

            List<String> bodies = jdbcTemplate.queryForList("select body from comments", String.class);
            List<String> oldBodies = jdbcTemplate.queryForList(
                    "select old_body from comment_history where old_body is not null", String.class);
            assertThat(bodies).noneMatch(b -> b.contains("4111"));
            assertThat(oldBodies).noneMatch(b -> b.contains("4111"));
            assertThat(historyRows(id)).extracting(r -> r.get("action")).containsExactly("EDITED", "REDACTED");
            assertThat(historyRows(id)).allSatisfy(r -> assertThat(r.get("old_body")).isNull());
        }

        @Test
        void redactionOnlyClearsHistoryOfThatComment() throws Exception {
            long ticketId = assignedTicket();
            long secret = createComment(ticketId, customer, "Secret");
            long other = createComment(ticketId, customer, "Other");
            edit(ticketId, other, customer, "Other edited").andExpect(status().isOk());

            redact(ticketId, secret, admin).andExpect(status().is2xxSuccessful());

            assertThat(historyRows(other)).extracting(r -> r.get("old_body")).containsExactly("Other");
        }

        @Test
        void deletedCommentShowsPlaceholderAndRedactedCommentIsHidden() throws Exception {
            long ticketId = assignedTicket();
            long kept = createComment(ticketId, customer, "Kept");
            long deleted = createComment(ticketId, customer, "Deleted");
            long redacted = createComment(ticketId, customer, "Redacted");
            remove(ticketId, deleted, customer).andExpect(status().isOk());
            redact(ticketId, redacted, admin).andExpect(status().is2xxSuccessful());

            for (User as : List.of(customer, agent, admin)) {
                JsonNode content = body(list(ticketId, as).andExpect(status().isOk())).get("content");
                Map<Long, JsonNode> byId = new HashMap<>();
                content.forEach(node -> byId.put(node.get("id").asLong(), node));

                assertThat(byId).containsOnlyKeys(kept, deleted);
                assertThat(byId.get(kept).get("body").asString()).isEqualTo("Kept");
                assertThat(byId.get(deleted).get("body").asString()).isEqualTo("Comment has been deleted");
            }
        }
    }

    @Nested
    class ConcurrentEdit {

        private static final String CARD = "card 4111-1111-1111-1111";

        private void assertRedactedAndClean(long id) {
            Map<String, Object> row = commentRow(id);
            assertThat(row.get("body")).isEqualTo("");
            assertThat(row.get("redacted_at")).isNotNull();
            assertThat(row.get("deleted_at")).isNotNull();
            assertThat(historyRows(id)).extracting(r -> r.get("action")).containsExactly("REDACTED");
            assertThat(historyRows(id)).allSatisfy(r -> assertThat(r.get("old_body")).isNull());
            assertThat(jdbcTemplate.queryForList("select body from comments", String.class))
                    .noneMatch(b -> b.contains("4111"));
            assertThat(jdbcTemplate.queryForList(
                    "select old_body from comment_history where old_body is not null", String.class))
                    .noneMatch(b -> b.contains("4111"));
        }

        @Test
        void editThatLoadedTheCommentBeforeRedactionCommittedFails() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, CARD);
            long versionSeenByAuthor = commentVersion(id);
            TransactionTemplate authorTx = new TransactionTemplate(transactionManager);
            ExecutorService adminThread = Executors.newSingleThreadExecutor();

            try {
                authorTx.executeWithoutResult(tx -> {
                    commentRepository.findById(id).orElseThrow();

                    try {
                        adminThread.submit(() -> redact(ticketId, id, admin).andExpect(status().isNoContent()))
                                .get(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    assertThat(commentVersion(id)).isGreaterThan(versionSeenByAuthor);

                    assertThatThrownBy(() -> commentService.edit(UserPrincipal.from(customer), id, ticketId,
                            new EditCommentRequest("card removed", versionSeenByAuthor)))
                            .isInstanceOf(OptimisticLockingFailureException.class);
                    tx.setRollbackOnly();
                });
            } finally {
                adminThread.shutdownNow();
            }

            assertRedactedAndClean(id);
        }

        @Test
        void editWithVersionReadBeforeRedactionIsRejectedWith409() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, CARD);
            long versionSeenByAuthor = commentVersion(id);

            redact(ticketId, id, admin).andExpect(status().isNoContent());

            edit(ticketId, id, customer, "card removed", versionSeenByAuthor)
                    .andExpect(status().isConflict());

            assertRedactedAndClean(id);
        }

        @Test
        void secondEditWithTheSameOldVersionIsRejectedWith409() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            long version = commentVersion(id);

            edit(ticketId, id, customer, "Second", version).andExpect(status().isOk());
            edit(ticketId, id, customer, "Third", version).andExpect(status().isConflict());

            assertThat(commentRow(id).get("body")).isEqualTo("Second");
            assertThat(historyRows(id)).extracting(r -> r.get("old_body")).containsExactly("First");
        }

        @Test
        void editWithoutVersionIsRejected() throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");

            send(patch(COMMENT, ticketId, id), customer, Map.of("body", "Second"))
                    .andExpect(status().isBadRequest());

            assertThat(commentRow(id).get("body")).isEqualTo("First");
            assertThat(historyRows(id)).isEmpty();
        }
    }

    @Nested
    class Validation {

        @ParameterizedTest
        @ValueSource(strings = { "", " ", "   \t  " })
        void blankBodyIsRejected(String blank) throws Exception {
            long ticketId = assignedTicket();

            create(ticketId, customer, blank).andExpect(status().isBadRequest());
            assertThat(commentCount()).isZero();
        }

        @Test
        void missingBodyIsRejected() throws Exception {
            long ticketId = assignedTicket();

            send(post(COMMENTS, ticketId), customer, "{}").andExpect(status().isBadRequest());
            assertThat(commentCount()).isZero();
        }

        @Test
        void bodyLongerThan2000IsRejected() throws Exception {
            long ticketId = assignedTicket();

            create(ticketId, customer, "a".repeat(2001)).andExpect(status().isBadRequest());
            assertThat(commentCount()).isZero();
        }

        @Test
        void bodyOf2000IsAccepted() throws Exception {
            long ticketId = assignedTicket();

            create(ticketId, customer, "a".repeat(2000)).andExpect(status().isCreated());
        }

        @Test
        void bodyIsTrimmed() throws Exception {
            long ticketId = assignedTicket();

            long id = createComment(ticketId, customer, "   Hello there  ");

            assertThat(commentRow(id).get("body")).isEqualTo("Hello there");
        }

        @ParameterizedTest
        @ValueSource(strings = { "", " ", "a" })
        void editValidatesBody(String suffix) throws Exception {
            long ticketId = assignedTicket();
            long id = createComment(ticketId, customer, "First");
            String body = suffix.equals("a") ? "a".repeat(2001) : suffix;

            edit(ticketId, id, customer, body).andExpect(status().isBadRequest());
            assertThat(commentRow(id).get("body")).isEqualTo("First");
        }

        @ParameterizedTest
        @ValueSource(strings = { "not-a-cursor!!", "Z2FyYmFnZQ" })
        void invalidCursorIsRejected(String cursor) throws Exception {
            long ticketId = assignedTicket();

            list(ticketId, customer, "cursor", cursor).andExpect(status().isBadRequest());
        }
    }

    private static List<Long> newestFirst(List<Long> ids) {
        List<Long> copy = new ArrayList<>(ids);
        Collections.reverse(copy);
        return copy;
    }

    private List<Long> walk(long ticketId, User as) throws Exception {
        List<Long> seen = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 50; page++) {
            String[] params = cursor == null ? new String[0] : new String[] { "cursor", cursor };
            JsonNode body = body(list(ticketId, as, params).andExpect(status().isOk()));
            body.get("content").forEach(node -> seen.add(node.get("id").asLong()));
            assertThat(body.get("content").size()).isLessThanOrEqualTo(PAGE_SIZE);
            if (!body.get("hasNext").asBoolean()) {
                assertThat(body.get("nextCursor").isNull()).isTrue();
                return seen;
            }
            assertThat(body.get("content").size()).isEqualTo(PAGE_SIZE);
            cursor = body.get("nextCursor").asString();
        }
        throw new AssertionError("Cursor never reached the last page");
    }

    @Nested
    class CursorList {

        private static final Instant T = Instant.parse("2026-01-01T10:00:00.123456Z");

        @Test
        void defaultPageSizeIs20NewestFirst() throws Exception {
            long ticketId = assignedTicket();
            List<Long> inserted = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                inserted.add(insertComment(ticketId, agent, "c" + i, false, T.plusSeconds(i)));
            }

            JsonNode body = body(list(ticketId, agent).andExpect(status().isOk()));

            List<Long> ids = new ArrayList<>();
            body.get("content").forEach(node -> ids.add(node.get("id").asLong()));
            assertThat(ids).containsExactlyElementsOf(newestFirst(inserted).subList(0, 20));
            assertThat(body.get("hasNext").asBoolean()).isTrue();
            assertThat(body.get("nextCursor").isNull()).isFalse();
        }

        @ParameterizedTest
        @ValueSource(strings = { "5", "100", "1000" })
        void clientCannotChangePageSize(String size) throws Exception {
            long ticketId = assignedTicket();
            for (int i = 0; i < 101; i++) {
                insertComment(ticketId, agent, "c" + i, false, T.plusSeconds(i));
            }

            assertThat(ids(list(ticketId, agent, "size", size))).hasSize(PAGE_SIZE);
        }

        @Test
        void identicalTimestampsWalkWithoutGapsOrDuplicates() throws Exception {
            long ticketId = assignedTicket();
            List<Long> inserted = new ArrayList<>();
            for (int i = 0; i < 55; i++) {
                inserted.add(insertComment(ticketId, agent, "c" + i, false, T));
            }

            List<Long> seen = walk(ticketId, agent);

            assertThat(seen).doesNotHaveDuplicates();
            assertThat(seen).containsExactlyElementsOf(newestFirst(inserted));
        }

        @Test
        void mixedTimestampsWalkInCreatedAtThenIdOrder() throws Exception {
            long ticketId = assignedTicket();
            List<long[]> rows = new ArrayList<>();
            for (int i = 0; i < 47; i++) {
                Instant at = T.plusSeconds(i / 4);
                rows.add(new long[] { insertComment(ticketId, agent, "c" + i, false, at), at.getEpochSecond() });
            }
            List<Long> expected = rows.stream()
                    .sorted((a, b) -> a[1] != b[1] ? Long.compare(b[1], a[1]) : Long.compare(b[0], a[0]))
                    .map(r -> r[0])
                    .toList();

            List<Long> seen = walk(ticketId, agent);

            assertThat(new HashSet<>(seen)).hasSize(seen.size());
            assertThat(seen).containsExactlyElementsOf(expected);
        }

        @Test
        void cursorStaysScopedToTicket() throws Exception {
            long ticketId = assignedTicket();
            long otherTicket = assignedTicket();
            List<Long> mine = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                mine.add(insertComment(ticketId, agent, "c" + i, false, T));
                insertComment(otherTicket, agent, "o" + i, false, T);
            }

            assertThat(walk(ticketId, agent)).containsExactlyElementsOf(newestFirst(mine));
        }
    }

    @Nested
    class QueryCount {

        private long statementsForListing(int authors) throws Exception {
            long ticketId = assignedTicket();
            List<User> users = new ArrayList<>();
            for (int i = 0; i < authors; i++) {
                users.add(save("Author " + authors + "-" + i, "author" + authors + "-" + i + "@example.com",
                        Role.AGENT));
            }
            Instant t = Instant.parse("2026-01-01T10:00:00Z");
            for (int i = 0; i < 20; i++) {
                insertComment(ticketId, users.get(i % users.size()), "c" + i, false, t.plusSeconds(i));
            }

            Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            statistics.clear();

            JsonNode body = body(list(ticketId, admin).andExpect(status().isOk()));

            long count = statistics.getPrepareStatementCount();
            assertThat(body.get("content")).hasSize(20);
            body.get("content").forEach(node -> assertThat(node.get("author").get("fullName").asString())
                    .startsWith("Author "));
            return count;
        }

        @Test
        void listingTwentyCommentsByFiveAuthorsRunsAFixedNumberOfQueries() throws Exception {
            long oneAuthor = statementsForListing(1);
            long fiveAuthors = statementsForListing(5);

            assertThat(fiveAuthors).isEqualTo(oneAuthor);
            assertThat(fiveAuthors).isLessThanOrEqualTo(3);
        }
    }
}

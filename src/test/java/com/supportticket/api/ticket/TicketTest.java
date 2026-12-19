package com.supportticket.api.ticket;

import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
class TicketTest {

    private static final String JWT_SECRET = Base64.getEncoder()
            .encodeToString("test-only-secret-that-is-long-enough!!".getBytes(StandardCharsets.UTF_8));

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
    EntityManager entityManager;
    @Autowired
    EntityManagerFactory entityManagerFactory;

    private User admin;
    private User subAdmin;
    private User agent;
    private User otherAgent;
    private User customer;
    private User otherCustomer;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("TRUNCATE ticket_actions, tickets, refresh_tokens, users, tags CASCADE");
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

    private void disable(User user) {
        user.setEnabled(false);
        userRepository.saveAndFlush(user);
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

    private ResultActions createAs(User as, String title) throws Exception {
        return send(post("/api/tickets"), as, Map.of("title", title, "description", "Something is broken"));
    }

    private long createTicket(User as) throws Exception {
        return body(createAs(as, "Login fails").andExpect(status().isCreated())).get("id").asLong();
    }

    private static Map<String, Object> adminCreate(Long reporterId) {
        Map<String, Object> request = new HashMap<>();
        request.put("title", "Created by staff");
        request.put("description", "Reported by phone");
        request.put("priority", "HIGH");
        request.put("category", "BILLING");
        request.put("reporterId", reporterId);
        return request;
    }

    private ResultActions assign(long ticketId, Long assigneeId, long version, User as) throws Exception {
        return send(patch("/api/tickets/{id}/assign", ticketId), as,
                Map.of("assigneeId", assigneeId, "version", version));
    }

    private long version(long ticketId) {
        return jdbcTemplate.queryForObject("select version from tickets where id = ?", Long.class, ticketId);
    }

    private void setStatus(long ticketId, TicketStatus status) {
        jdbcTemplate.update("update tickets set status = ? where id = ?", status.name(), ticketId);
    }

    private long ticketCount(User reporter) {
        return jdbcTemplate.queryForObject(
                "select count(*) from tickets where reporter_id = ?", Long.class, reporter.getId());
    }

    private long allTickets() {
        return jdbcTemplate.queryForObject("select count(*) from tickets", Long.class);
    }

    private List<Map<String, Object>> actions(long ticketId) {
        return jdbcTemplate.queryForList(
                "select action, acted_by, old_value, new_value from ticket_actions where ticket_id = ? order by id",
                ticketId);
    }

    private static long actedBy(Map<String, Object> action) {
        return ((Number) action.get("acted_by")).longValue();
    }

    private ObjectNode withoutInstance(ResultActions result) throws Exception {
        ObjectNode node = (ObjectNode) body(result);
        node.remove("instance");
        return node;
    }

    private ResultActions act(String action, long ticketId, User as) throws Exception {
        return send(patch("/api/tickets/{id}/" + action, ticketId), as);
    }

    private long assignedTicket() throws Exception {
        long id = createTicket(customer);
        assign(id, agent.getId(), 0, admin).andExpect(status().isOk());
        return id;
    }

    private long resolvedTicket() throws Exception {
        long id = assignedTicket();
        act("resolve", id, agent).andExpect(status().isOk());
        return id;
    }

    private String statusOf(long ticketId) {
        return jdbcTemplate.queryForObject("select status from tickets where id = ?", String.class, ticketId);
    }

    private Long assigneeOf(long ticketId) {
        return jdbcTemplate.queryForObject("select assignee_id from tickets where id = ?", Long.class, ticketId);
    }

    private void assertLastStatusChange(long ticketId, TicketStatus from, TicketStatus to, User by) {
        List<Map<String, Object>> all = actions(ticketId);
        Map<String, Object> last = all.get(all.size() - 1);
        assertThat(last.get("action")).isEqualTo("STATUS_CHANGED");
        assertThat(last.get("old_value")).isEqualTo(from.name());
        assertThat(last.get("new_value")).isEqualTo(to.name());
        assertThat(actedBy(last)).isEqualTo(by.getId());
    }

    private static List<Integer> runTogether(int count, Callable<ResultActions> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call().andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Nested
    class CustomerCreate {

        @Test
        void createsOpenTicketWithPendingAiAndOneCreatedAction() throws Exception {
            ResultActions result = createAs(customer, "  Login fails  ")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.title").value("Login fails"))
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.assignee").doesNotExist())
                    .andExpect(jsonPath("$.staffInfo").doesNotExist())
                    .andExpect(jsonPath("$.aiAnalysisResponse").doesNotExist());
            long id = body(result).get("id").asLong();
            assertThat(result.andReturn().getResponse().getHeader("Location")).isEqualTo("/api/tickets/" + id);

            Map<String, Object> row = jdbcTemplate.queryForMap("select * from tickets where id = ?", id);
            assertThat(row.get("status")).isEqualTo("OPEN");
            assertThat(row.get("ai_status")).isEqualTo("PENDING");
            assertThat(row.get("ai_summary")).isNull();
            assertThat(row.get("ai_suggested_priority")).isNull();
            assertThat(row.get("ai_suggested_category")).isNull();
            assertThat(row.get("assignee_id")).isNull();
            assertThat(((Number) row.get("reporter_id")).longValue()).isEqualTo(customer.getId());

            List<Map<String, Object>> actions = actions(id);
            assertThat(actions).hasSize(1);
            assertThat(actions.get(0).get("action")).isEqualTo("CREATED");
            assertThat(actedBy(actions.get(0))).isEqualTo(customer.getId());
        }

        @Test
        void fourthActiveTicketIsRejectedButStaffCanStillCreateOne() throws Exception {
            for (int i = 0; i < 3; i++) {
                createTicket(customer);
            }

            createAs(customer, "Fourth")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.title").value("Limit exceeded"))
                    .andExpect(jsonPath("$.detail").value("You can not have more than 3 open tickets"));
            assertThat(ticketCount(customer)).isEqualTo(3);

            send(post("/api/tickets/admin"), admin, adminCreate(customer.getId()))
                    .andExpect(status().isCreated());
            assertThat(ticketCount(customer)).isEqualTo(4);
        }

        @Test
        void closedTicketDoesNotCountTowardTheLimit() throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);
            setStatus(first, TicketStatus.CLOSED);

            createAs(customer, "Fourth").andExpect(status().isCreated());

            assertThat(ticketCount(customer)).isEqualTo(4);
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "ASSIGNED", "RESOLVED" })
        void assignedAndResolvedTicketsStillCount(TicketStatus ticketStatus) throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);
            setStatus(first, ticketStatus);

            createAs(customer, "Fourth").andExpect(status().isConflict());
        }

        @Test
        void limitIsPerCustomer() throws Exception {
            for (int i = 0; i < 3; i++) {
                createTicket(customer);
            }

            createAs(otherCustomer, "Mine").andExpect(status().isCreated());
        }

        @RepeatedTest(5)
        void parallelCreatesCannotExceedTheLimit() throws Exception {
            createTicket(customer);
            createTicket(customer);

            List<Integer> statuses = runTogether(2, () -> createAs(customer, "Parallel"));

            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(ticketCount(customer)).isEqualTo(3);
        }

        @Test
        void disabledCustomerCannotCreate() throws Exception {
            String token = jwtService.generateAccessToken(UserPrincipal.from(customer));
            disable(customer);

            mockMvc.perform(post("/api/tickets").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"title\": \"x\", \"description\": \"y\"}"))
                    .andExpect(status().isUnauthorized());

            assertThat(ticketCount(customer)).isZero();
        }

        @ParameterizedTest
        @CsvSource({ "'', ok, title", "'   ', ok, title", "ok, '', description", "ok, '  ', description" })
        void blankFieldsAreRejected(String title, String description, String field) throws Exception {
            send(post("/api/tickets"), customer, Map.of("title", title, "description", description))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + field).exists());
        }

        @ParameterizedTest
        @CsvSource({ "200, 500, 201", "201, 500, 400", "200, 501, 400" })
        void lengthLimits(int titleLength, int descriptionLength, int expected) throws Exception {
            send(post("/api/tickets"), customer,
                    Map.of("title", "t".repeat(titleLength), "description", "d".repeat(descriptionLength)))
                    .andExpect(status().is(expected));
        }

        @ParameterizedTest
        @ValueSource(strings = { "status", "priority", "reporterId", "aiStatus" })
        void customerCannotSetProtectedFields(String field) throws Exception {
            Map<String, Object> request = new HashMap<>(Map.of("title", "x", "description", "y"));
            request.put(field, "CLOSED");

            send(post("/api/tickets"), customer, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Unknown field '" + field + "'"));

            assertThat(ticketCount(customer)).isZero();
        }
    }

    @Nested
    class AdminCreate {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void createsForCustomerAndRecordsStaffAsActor(Role role) throws Exception {
            User staff = actor(role);

            ResultActions result = send(post("/api/tickets/admin"), staff, adminCreate(customer.getId()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.staffInfo.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.staffInfo.reporter.email").value("customer@example.com"))
                    .andExpect(jsonPath("$.assignee").isEmpty())
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.staffInfo.priority").value("HIGH"))
                    .andExpect(jsonPath("$.staffInfo.category").value("BILLING"))
                    .andExpect(jsonPath("$.staffInfo.aiSummary").isEmpty())
                    .andExpect(jsonPath("$.aiAnalysisResponse.aiStatus").value("PENDING"))
                    .andExpect(jsonPath("$.aiAnalysisResponse.aiSuggestedPriority").isEmpty())
                    .andExpect(jsonPath("$.aiAnalysisResponse.aiSuggestedCategory").isEmpty());
            JsonNode created = body(result);
            assertThat(result.andReturn().getResponse().getHeader("Location"))
                    .isEqualTo("/api/tickets/" + created.get("id").asLong());

            List<Map<String, Object>> actions = actions(created.get("id").asLong());
            assertThat(actions).hasSize(1);
            assertThat(actions.get(0).get("action")).isEqualTo("CREATED");
            assertThat(actedBy(actions.get(0))).isEqualTo(staff.getId());
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void rejectsNonCustomerReporter(Role role) throws Exception {
            send(post("/api/tickets/admin"), admin, adminCreate(actor(role).getId()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("You can not create tickets to non customer users"));

            assertThat(allTickets()).isZero();
        }

        @Test
        void rejectsDisabledCustomer() throws Exception {
            disable(customer);

            send(post("/api/tickets/admin"), admin, adminCreate(customer.getId()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("This user is not enabled"));

            assertThat(allTickets()).isZero();
        }

        @Test
        void rejectsUnknownReporter() throws Exception {
            send(post("/api/tickets/admin"), admin, adminCreate(Long.MAX_VALUE))
                    .andExpect(status().isNotFound());

            assertThat(allTickets()).isZero();
        }

        @ParameterizedTest
        @ValueSource(strings = { "title", "description", "priority", "category", "reporterId" })
        void requiredFieldIsMissing(String field) throws Exception {
            Map<String, Object> request = adminCreate(customer.getId());
            request.remove(field);

            send(post("/api/tickets/admin"), admin, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + field).exists());
        }

        @Test
        void unknownPriorityListsAllowedValues() throws Exception {
            Map<String, Object> request = adminCreate(customer.getId());
            request.put("priority", "URGENT");

            send(post("/api/tickets/admin"), admin, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail")
                            .value("Invalid value 'URGENT'. Allowed values: LOW, MEDIUM, HIGH, CRITICAL"));
        }
    }

    @Nested
    class GetById {

        @Test
        void customerSeesOwnTicket() throws Exception {
            long id = createTicket(customer);

            send(get("/api/tickets/{id}", id), customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.title").value("Login fails"))
                    .andExpect(jsonPath("$.assignee").doesNotExist())
                    .andExpect(jsonPath("$.staffInfo").doesNotExist())
                    .andExpect(jsonPath("$.aiAnalysisResponse").doesNotExist());
        }

        @Test
        void otherCustomerGets404IdenticalToMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode foreign = withoutInstance(send(get("/api/tickets/{id}", id), otherCustomer)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(send(get("/api/tickets/{id}", Long.MAX_VALUE), otherCustomer)
                    .andExpect(status().isNotFound()));

            assertThat(foreign).isEqualTo(missing);
        }

        @Test
        void agentGets404ForUnassignedTicketIdenticalToMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode unassigned = withoutInstance(send(get("/api/tickets/{id}", id), agent)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(send(get("/api/tickets/{id}", Long.MAX_VALUE), agent)
                    .andExpect(status().isNotFound()));

            assertThat(unassigned).isEqualTo(missing);
        }

        @Test
        void assignedAgentSeesTheTicketButOtherAgentsDoNot() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            send(get("/api/tickets/{id}", id), agent)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.status").value("ASSIGNED"))
                    .andExpect(jsonPath("$.staffInfo.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.assignee").doesNotExist())
                    .andExpect(jsonPath("$.aiAnalysisResponse").doesNotExist());

            send(get("/api/tickets/{id}", id), otherAgent).andExpect(status().isNotFound());
        }

        @Test
        void agentLosesAccessAfterReassignment() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());
            assign(id, otherAgent.getId(), version(id), admin).andExpect(status().isOk());

            send(get("/api/tickets/{id}", id), agent).andExpect(status().isNotFound());
            send(get("/api/tickets/{id}", id), otherAgent).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void staffSeeAnyTicket(Role role) throws Exception {
            long id = createTicket(customer);

            send(get("/api/tickets/{id}", id), actor(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.aiAnalysisResponse.aiStatus").value("PENDING"));
        }

        @Test
        void everyRoleGetsTheFullDescription() throws Exception {
            String description = "0123456789".repeat(30);
            long id = body(send(post("/api/tickets"), customer, Map.of("title", "Long description",
                    "description", description)).andExpect(status().isCreated())).get("id").asLong();
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            send(get("/api/tickets/{id}", id), customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.description").value(description));
            send(get("/api/tickets/{id}", id), agent)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.description").value(description));
            send(get("/api/tickets/{id}", id), admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.description").value(description));
        }

        @Test
        void staffGet404ForMissingTicket() throws Exception {
            send(get("/api/tickets/{id}", Long.MAX_VALUE), admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }
    }

    @Nested
    class Assign {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void firstAssignmentRecordsAssignmentAndStatusChange(Role role) throws Exception {
            User staff = actor(role);
            long id = createTicket(customer);

            assign(id, agent.getId(), 0, staff)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ASSIGNED"))
                    .andExpect(jsonPath("$.assignee.id").value(agent.getId()))
                    .andExpect(jsonPath("$.version").value(1));

            List<Map<String, Object>> actions = actions(id);
            assertThat(actions).extracting(a -> a.get("action"))
                    .containsExactly("CREATED", "ASSIGNED", "STATUS_CHANGED");
            assertThat(actions.get(1).get("old_value")).isNull();
            assertThat(actions.get(1).get("new_value")).isEqualTo(agent.getId().toString());
            assertThat(actions.get(2).get("old_value")).isEqualTo("OPEN");
            assertThat(actions.get(2).get("new_value")).isEqualTo("ASSIGNED");
            assertThat(actedBy(actions.get(1))).isEqualTo(staff.getId());
            assertThat(actedBy(actions.get(2))).isEqualTo(staff.getId());
        }

        @Test
        void reassignmentRecordsOldAndNewAssigneeWithoutStatusChange() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            assign(id, otherAgent.getId(), 1, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assignee.id").value(otherAgent.getId()))
                    .andExpect(jsonPath("$.version").value(2));

            List<Map<String, Object>> actions = actions(id);
            assertThat(actions).extracting(a -> a.get("action"))
                    .containsExactly("CREATED", "ASSIGNED", "STATUS_CHANGED", "ASSIGNED");
            assertThat(actions.get(3).get("old_value")).isEqualTo(agent.getId().toString());
            assertThat(actions.get(3).get("new_value")).isEqualTo(otherAgent.getId().toString());
        }

        @Test
        void sameAssigneeIsRejected() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            assign(id, agent.getId(), 1, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Ticket is already assigned to this user"));

            assertThat(actions(id)).hasSize(3);
            assertThat(version(id)).isEqualTo(1);
        }

        @Test
        void staleVersionIsRejected() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            assign(id, otherAgent.getId(), 0, admin)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("This ticket has been updated, refresh"));

            assertThat(actions(id)).hasSize(3);
            send(get("/api/tickets/{id}", id), admin)
                    .andExpect(jsonPath("$.assignee.id").value(agent.getId()));
        }

        @Test
        void parallelAssignmentsWithSameVersionSucceedOnlyOnce() throws Exception {
            long id = createTicket(customer);

            List<Integer> statuses = runTogether(2, () -> assign(id, agent.getId(), 0, admin));

            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
            assertThat(actions(id)).hasSize(3);
            assertThat(version(id)).isEqualTo(1);
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "RESOLVED", "CLOSED" })
        void onlyOpenOrAssignedTicketsCanBeAssigned(TicketStatus ticketStatus) throws Exception {
            long id = createTicket(customer);
            setStatus(id, ticketStatus);

            assign(id, agent.getId(), 0, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Only open or assigned tickets can be assigned"));

            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void customerCannotBeAssignee() throws Exception {
            long id = createTicket(customer);

            assign(id, otherCustomer.getId(), 0, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Customers can not be assigned as agents"));

            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void disabledAssigneeIsRejected() throws Exception {
            long id = createTicket(customer);
            disable(agent);

            assign(id, agent.getId(), 0, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("This user is not enabled"));
        }

        @Test
        void unknownAssigneeReturns404() throws Exception {
            long id = createTicket(customer);

            assign(id, Long.MAX_VALUE, 0, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("User not found"));
        }

        @Test
        void unknownTicketReturns404() throws Exception {
            assign(Long.MAX_VALUE, agent.getId(), 0, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }

        @Test
        void subAdminCanAssignThemselves() throws Exception {
            long id = createTicket(customer);

            assign(id, subAdmin.getId(), 0, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ASSIGNED"))
                    .andExpect(jsonPath("$.assignee.id").value(subAdmin.getId()));

            assertThat(assigneeOf(id)).isEqualTo(subAdmin.getId());
            assertThat(actedBy(actions(id).get(1))).isEqualTo(subAdmin.getId());
        }

        @Test
        void subAdminWithHighIdCanAssignThemselves() throws Exception {
            jdbcTemplate.update("update users set id = 1000000 where id = ?", subAdmin.getId());
            User highIdSubAdmin = userRepository.findById(1_000_000L).orElseThrow();
            long id = createTicket(customer);

            assign(id, 1_000_000L, 0, highIdSubAdmin).andExpect(status().isOk());

            assertThat(assigneeOf(id)).isEqualTo(1_000_000L);
        }

        @Test
        void subAdminCannotAssignAnotherSubAdmin() throws Exception {
            User otherSubAdmin = save("Other Sub Admin", "other-sub@example.com", Role.SUB_ADMIN);
            long id = createTicket(customer);

            assign(id, otherSubAdmin.getId(), 0, subAdmin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("SUB_ADMIN can not assign ADMIN or another SUB_ADMIN"));

            assertThat(assigneeOf(id)).isNull();
            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void subAdminCannotAssignAdmin() throws Exception {
            long id = createTicket(customer);

            assign(id, admin.getId(), 0, subAdmin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("SUB_ADMIN can not assign ADMIN or another SUB_ADMIN"));

            assertThat(assigneeOf(id)).isNull();
            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @ValueSource(strings = { "version", "assigneeId" })
        void requiredFieldIsMissing(String field) throws Exception {
            long id = createTicket(customer);
            Map<String, Object> request = new HashMap<>(Map.of("assigneeId", agent.getId(), "version", 0));
            request.remove(field);

            send(patch("/api/tickets/{id}/assign", id), admin, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + field).exists());
        }
    }

    @Nested
    class Resolve {

        @Test
        void assignedAgentResolvesAndActionIsRecorded() throws Exception {
            long id = assignedTicket();

            act("resolve", id, agent)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RESOLVED"))
                    .andExpect(jsonPath("$.version").value(2));

            assertThat(statusOf(id)).isEqualTo("RESOLVED");
            assertThat(version(id)).isEqualTo(2);
            assertThat(actions(id)).hasSize(4);
            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.RESOLVED, agent);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void staffCanResolveAssignedTicket(Role role) throws Exception {
            long id = assignedTicket();

            act("resolve", id, actor(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RESOLVED"));

            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.RESOLVED, actor(role));
        }

        @Test
        void otherAgentGetsSameNotFoundAsMissingTicket() throws Exception {
            long id = assignedTicket();

            ObjectNode foreign = withoutInstance(act("resolve", id, otherAgent).andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(act("resolve", Long.MAX_VALUE, otherAgent)
                    .andExpect(status().isNotFound()));

            assertThat(foreign).isEqualTo(missing);
            assertThat(statusOf(id)).isEqualTo("ASSIGNED");
            assertThat(actions(id)).hasSize(3);
        }

        @Test
        void agentCannotResolveUnassignedTicket() throws Exception {
            long id = createTicket(customer);

            act("resolve", id, agent).andExpect(status().isNotFound());

            assertThat(statusOf(id)).isEqualTo("OPEN");
        }

        @Test
        void previousAgentLosesResolveAfterReassignment() throws Exception {
            long id = assignedTicket();
            assign(id, otherAgent.getId(), 1, admin).andExpect(status().isOk());

            act("resolve", id, agent).andExpect(status().isNotFound());
            act("resolve", id, otherAgent).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "RESOLVED", "CLOSED" })
        void onlyAssignedTicketsCanBeResolved(TicketStatus current) throws Exception {
            long id = assignedTicket();
            setStatus(id, current);

            act("resolve", id, agent)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Only assigned tickets can be resolved"));

            assertThat(statusOf(id)).isEqualTo(current.name());
            assertThat(actions(id)).hasSize(3);
        }

        @Test
        void disabledAgentIsRejected() throws Exception {
            long id = assignedTicket();
            disable(agent);

            act("resolve", id, agent).andExpect(status().isUnauthorized());

            assertThat(statusOf(id)).isEqualTo("ASSIGNED");
        }
    }

    @Nested
    class AdminClose {

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "OPEN", "ASSIGNED", "RESOLVED" })
        void staffCloseFromAnyActiveStatus(TicketStatus current) throws Exception {
            long id = createTicket(customer);
            setStatus(id, current);

            act("close", id, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CLOSED"))
                    .andExpect(jsonPath("$.version").value(1));

            assertThat(statusOf(id)).isEqualTo("CLOSED");
            assertThat(actions(id)).hasSize(2);
            assertLastStatusChange(id, current, TicketStatus.CLOSED, admin);
        }

        @Test
        void subAdminCanClose() throws Exception {
            long id = assignedTicket();

            act("close", id, subAdmin).andExpect(status().isOk());

            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.CLOSED, subAdmin);
        }

        @Test
        void closingTwiceIsRejected() throws Exception {
            long id = createTicket(customer);
            act("close", id, admin).andExpect(status().isOk());

            act("close", id, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Ticket is already closed"));

            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void unknownTicketIsNotFound() throws Exception {
            act("close", Long.MAX_VALUE, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }

        @Test
        void closingFreesALimitSlot() throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);
            createAs(customer, "Fourth").andExpect(status().isConflict());

            act("close", first, admin).andExpect(status().isOk());

            createAs(customer, "Fourth").andExpect(status().isCreated());
        }

        @RepeatedTest(3)
        void parallelClosesRecordOneAction() throws Exception {
            long id = assignedTicket();

            List<Integer> statuses = runTogether(2, () -> act("close", id, admin));

            assertThat(statuses).containsOnlyOnce(200);
            assertThat(statuses).anyMatch(code -> code == 400 || code == 409);
            assertThat(statusOf(id)).isEqualTo("CLOSED");
            assertThat(actions(id)).filteredOn(a -> "CLOSED".equals(a.get("new_value"))).hasSize(1);
        }
    }

    @Nested
    class CustomerClose {

        @Test
        void reporterClosesOwnTicket() throws Exception {
            long id = assignedTicket();

            act("close", id, customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assignee").doesNotExist())
                    .andExpect(jsonPath("$.staffInfo").doesNotExist());

            assertThat(statusOf(id)).isEqualTo("CLOSED");
            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.CLOSED, customer);
        }

        @Test
        void otherCustomerGetsSameNotFoundAsMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode foreign = withoutInstance(act("close", id, otherCustomer)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(act("close", Long.MAX_VALUE, otherCustomer)
                    .andExpect(status().isNotFound()));

            assertThat(foreign).isEqualTo(missing);
            assertThat(statusOf(id)).isEqualTo("OPEN");
            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void closingTwiceIsRejected() throws Exception {
            long id = createTicket(customer);
            act("close", id, customer).andExpect(status().isOk());

            act("close", id, customer)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Ticket is already closed"));

            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void closingFreesALimitSlot() throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);

            act("close", first, customer).andExpect(status().isOk());

            createAs(customer, "Fourth").andExpect(status().isCreated());
        }
    }

    @Nested
    class RejectResolve {

        @Test
        void reporterRejectsResolutionAndTicketGoesBackToSameAgent() throws Exception {
            long id = resolvedTicket();

            act("reject-resolve", id, customer).andExpect(status().isOk());

            assertThat(statusOf(id)).isEqualTo("ASSIGNED");
            assertThat(assigneeOf(id)).isEqualTo(agent.getId());
            assertLastStatusChange(id, TicketStatus.RESOLVED, TicketStatus.ASSIGNED, customer);

            act("resolve", id, agent).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "OPEN", "ASSIGNED", "CLOSED" })
        void onlyResolvedTicketsCanBeRejected(TicketStatus current) throws Exception {
            long id = createTicket(customer);
            setStatus(id, current);

            act("reject-resolve", id, customer)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Only resolved tickets can be rejected"));

            assertThat(statusOf(id)).isEqualTo(current.name());
            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void otherCustomerGetsNotFound() throws Exception {
            long id = resolvedTicket();

            act("reject-resolve", id, otherCustomer).andExpect(status().isNotFound());

            assertThat(statusOf(id)).isEqualTo("RESOLVED");
        }
    }

    @Nested
    class Reopen {

        @Test
        void closedTicketWithEnabledAssigneeGoesBackToAssigned() throws Exception {
            long id = assignedTicket();
            act("close", id, admin).andExpect(status().isOk());

            act("reopen", id, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ASSIGNED"))
                    .andExpect(jsonPath("$.assignee.id").value(agent.getId()));

            assertThat(assigneeOf(id)).isEqualTo(agent.getId());
            assertLastStatusChange(id, TicketStatus.CLOSED, TicketStatus.ASSIGNED, admin);
        }

        @Test
        void closedTicketWithoutAssigneeGoesBackToOpen() throws Exception {
            long id = createTicket(customer);
            act("close", id, admin).andExpect(status().isOk());

            act("reopen", id, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OPEN"));

            assertLastStatusChange(id, TicketStatus.CLOSED, TicketStatus.OPEN, subAdmin);
        }

        @Test
        void disabledAssigneeIsDroppedAndTicketGoesBackToOpen() throws Exception {
            long id = assignedTicket();
            act("close", id, admin).andExpect(status().isOk());
            disable(agent);

            act("reopen", id, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.assignee").isEmpty());

            assertThat(assigneeOf(id)).isNull();
            assertLastStatusChange(id, TicketStatus.CLOSED, TicketStatus.OPEN, admin);
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = { "OPEN", "ASSIGNED", "RESOLVED" })
        void onlyClosedTicketsCanBeReopened(TicketStatus current) throws Exception {
            long id = createTicket(customer);
            setStatus(id, current);

            act("reopen", id, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Only closed tickets can be reopened"));

            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void unknownTicketIsNotFound() throws Exception {
            act("reopen", Long.MAX_VALUE, admin).andExpect(status().isNotFound());
        }
    }

    private ResultActions changeField(String field, long ticketId, String value, Long version, User as)
            throws Exception {
        Map<String, Object> request = new HashMap<>();
        request.put(field, value);
        request.put("version", version);
        return send(patch("/api/tickets/{id}/" + field, ticketId), as, request);
    }

    private void assertLastAction(long ticketId, String type, String from, String to, User by) {
        List<Map<String, Object>> all = actions(ticketId);
        Map<String, Object> last = all.get(all.size() - 1);
        assertThat(last.get("action")).isEqualTo(type);
        assertThat(last.get("old_value")).isEqualTo(from);
        assertThat(last.get("new_value")).isEqualTo(to);
        assertThat(actedBy(last)).isEqualTo(by.getId());
    }

    @Nested
    class ChangePriority {

        @Test
        void staffChangePriorityAndEachChangeIsRecorded() throws Exception {
            long id = createTicket(customer);

            changeField("priority", id, "HIGH", 0L, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.priority").value("HIGH"))
                    .andExpect(jsonPath("$.version").value(1));
            assertLastAction(id, "PRIORITY_CHANGED", null, "HIGH", admin);

            changeField("priority", id, "CRITICAL", 1L, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.priority").value("CRITICAL"))
                    .andExpect(jsonPath("$.version").value(2));
            assertLastAction(id, "PRIORITY_CHANGED", "HIGH", "CRITICAL", subAdmin);

            assertThat(jdbcTemplate.queryForObject("select priority from tickets where id = ?", String.class, id))
                    .isEqualTo("CRITICAL");
            assertThat(actions(id)).hasSize(3);
        }

        @Test
        void staleVersionIsRejected() throws Exception {
            long id = createTicket(customer);
            changeField("priority", id, "HIGH", 0L, admin).andExpect(status().isOk());

            changeField("priority", id, "LOW", 0L, subAdmin)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("This ticket has been updated, refresh"));

            assertThat(version(id)).isEqualTo(1);
            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void unknownTicketIsNotFound() throws Exception {
            changeField("priority", Long.MAX_VALUE, "HIGH", 0L, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }

        @ParameterizedTest
        @CsvSource(value = { "NULL, 0", "HIGH, NULL", "URGENT, 0" }, nullValues = "NULL")
        void invalidRequestIsRejected(String priority, Long version) throws Exception {
            long id = createTicket(customer);

            changeField("priority", id, priority, version, admin).andExpect(status().isBadRequest());

            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "CUSTOMER", "AGENT" })
        void onlyStaffCanChangePriority(Role role) throws Exception {
            long id = assignedTicket();

            changeField("priority", id, "HIGH", 1L, actor(role)).andExpect(status().isForbidden());

            assertThat(version(id)).isEqualTo(1);
        }
    }

    @Nested
    class ChangeCategory {

        @Test
        void staffChangeCategoryAndEachChangeIsRecorded() throws Exception {
            long id = createTicket(customer);

            changeField("category", id, "BILLING", 0L, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.category").value("BILLING"))
                    .andExpect(jsonPath("$.version").value(1));
            assertLastAction(id, "CATEGORY_CHANGED", null, "BILLING", admin);

            changeField("category", id, "BUG", 1L, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.category").value("BUG"))
                    .andExpect(jsonPath("$.version").value(2));
            assertLastAction(id, "CATEGORY_CHANGED", "BILLING", "BUG", subAdmin);

            assertThat(jdbcTemplate.queryForObject("select category from tickets where id = ?", String.class, id))
                    .isEqualTo("BUG");
            assertThat(actions(id)).hasSize(3);
        }

        @Test
        void staleVersionIsRejected() throws Exception {
            long id = createTicket(customer);
            changeField("category", id, "BILLING", 0L, admin).andExpect(status().isOk());

            changeField("category", id, "ACCOUNT", 0L, subAdmin)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("This ticket has been updated, refresh"));

            assertThat(version(id)).isEqualTo(1);
            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void unknownTicketIsNotFound() throws Exception {
            changeField("category", Long.MAX_VALUE, "BILLING", 0L, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }

        @ParameterizedTest
        @CsvSource(value = { "NULL, 0", "BILLING, NULL", "SHIPPING, 0" }, nullValues = "NULL")
        void invalidRequestIsRejected(String category, Long version) throws Exception {
            long id = createTicket(customer);

            changeField("category", id, category, version, admin).andExpect(status().isBadRequest());

            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "CUSTOMER", "AGENT" })
        void onlyStaffCanChangeCategory(Role role) throws Exception {
            long id = assignedTicket();

            changeField("category", id, "BILLING", 1L, actor(role)).andExpect(status().isForbidden());

            assertThat(version(id)).isEqualTo(1);
        }
    }

    @Nested
    class ListTickets {

        private static final String CUSTOMER_LIST = "/api/tickets/mine";
        private static final String AGENT_LIST = "/api/tickets/agent";
        private static final String ADMIN_LIST = "/api/tickets/admin";
        private static final Instant T = Instant.parse("2026-01-01T10:00:00.123456Z");

        private long insert(User reporter, User assignee, String title, TicketStatus status,
                String priority, String category, Instant createdAt) {
            return jdbcTemplate.queryForObject("""
                    insert into tickets (title, description, reporter_id, assignee_id, status, priority, category,
                                         ai_status, created_at, updated_at)
                    values (?, 'Details', ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                    returning id
                    """, Long.class, title, reporter.getId(), assignee == null ? null : assignee.getId(),
                    status.name(), priority, category, Timestamp.from(createdAt), Timestamp.from(createdAt));
        }

        private long insert(User reporter, String title) {
            return insert(reporter, null, title, TicketStatus.OPEN, null, null, T);
        }

        private ResultActions list(String path, User as, String... params) throws Exception {
            MockHttpServletRequestBuilder builder = get(path);
            for (int i = 0; i < params.length; i += 2) {
                builder.param(params[i], params[i + 1]);
            }
            return send(builder, as);
        }

        private List<Long> newestFirst(List<Long> ids) {
            List<Long> copy = new ArrayList<>(ids);
            Collections.reverse(copy);
            return copy;
        }

        private List<Long> ids(ResultActions result) throws Exception {
            List<Long> ids = new ArrayList<>();
            body(result.andExpect(status().isOk())).get("content").forEach(node -> ids.add(node.get("id").asLong()));
            return ids;
        }

        private List<Long> walk(String path, User as, String... filters) throws Exception {
            List<Long> seen = new ArrayList<>();
            String cursor = null;
            for (int page = 0; page < 50; page++) {
                List<String> params = new ArrayList<>(List.of(filters));
                params.addAll(List.of("size", "10"));
                if (cursor != null) {
                    params.addAll(List.of("cursor", cursor));
                }
                JsonNode body = body(list(path, as, params.toArray(String[]::new)).andExpect(status().isOk()));
                body.get("content").forEach(node -> seen.add(node.get("id").asLong()));
                boolean hasNext = body.get("hasNext").asBoolean();
                assertThat(body.get("content").size()).isLessThanOrEqualTo(10);
                if (!hasNext) {
                    assertThat(body.get("nextCursor").isNull()).isTrue();
                    return seen;
                }
                assertThat(body.get("content").size()).isEqualTo(10);
                cursor = body.get("nextCursor").asString();
            }
            throw new AssertionError("Cursor never reached the last page");
        }

        @Test
        void customerSeesOnlyOwnTicketsEvenWhenAskingForOthers() throws Exception {
            long mine = insert(customer, "Mine");
            long theirs = insert(otherCustomer, "Theirs");

            assertThat(ids(list(CUSTOMER_LIST, customer))).containsExactly(mine);
            assertThat(ids(list(CUSTOMER_LIST, customer, "reporterId", otherCustomer.getId().toString())))
                    .containsExactly(mine);
            assertThat(ids(list(CUSTOMER_LIST, customer, "assigneeId", agent.getId().toString())))
                    .containsExactly(mine);
            assertThat(ids(list(CUSTOMER_LIST, customer, "search", "Theirs"))).isEmpty();
            assertThat(ids(list(CUSTOMER_LIST, otherCustomer))).containsExactly(theirs);
        }

        @Test
        void agentSeesOnlyAssignedTicketsEvenWhenAskingForOthers() throws Exception {
            long mine = insert(customer, agent, "Mine", TicketStatus.ASSIGNED, null, null, T);
            long theirs = insert(customer, otherAgent, "Theirs", TicketStatus.ASSIGNED, null, null, T);
            insert(customer, "Unassigned");

            assertThat(ids(list(AGENT_LIST, agent))).containsExactly(mine);
            assertThat(ids(list(AGENT_LIST, agent, "assigneeId", otherAgent.getId().toString())))
                    .containsExactly(mine);
            assertThat(ids(list(AGENT_LIST, agent, "reporterId", customer.getId().toString())))
                    .containsExactly(mine);
            assertThat(ids(list(AGENT_LIST, agent, "search", "Theirs"))).isEmpty();
            assertThat(ids(list(AGENT_LIST, otherAgent))).containsExactly(theirs);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "ADMIN", "SUB_ADMIN" })
        void staffSeeEveryTicket(Role role) throws Exception {
            insert(customer, "One");
            insert(otherCustomer, "Two");
            insert(customer, agent, "Three", TicketStatus.ASSIGNED, null, null, T);

            assertThat(ids(list(ADMIN_LIST, actor(role)))).hasSize(3);
        }

        @Test
        void listEndpointsAreRoleScoped() throws Exception {
            list(CUSTOMER_LIST, agent).andExpect(status().isForbidden());
            list(CUSTOMER_LIST, admin).andExpect(status().isForbidden());
            list(AGENT_LIST, customer).andExpect(status().isForbidden());
            list(AGENT_LIST, admin).andExpect(status().isForbidden());
            list(ADMIN_LIST, customer).andExpect(status().isForbidden());
            list(ADMIN_LIST, agent).andExpect(status().isForbidden());
        }

        @Test
        void adminFiltersCombineWithAnd() throws Exception {
            long match = insert(customer, agent, "Card declined", TicketStatus.ASSIGNED, "HIGH", "BILLING", T);
            insert(customer, agent, "Card declined", TicketStatus.ASSIGNED, "LOW", "BILLING", T);
            insert(customer, agent, "Card declined", TicketStatus.OPEN, "HIGH", "BILLING", T);
            insert(customer, agent, "Card declined", TicketStatus.ASSIGNED, "HIGH", "BUG", T);
            insert(customer, otherAgent, "Card declined", TicketStatus.ASSIGNED, "HIGH", "BILLING", T);
            insert(otherCustomer, agent, "Card declined", TicketStatus.ASSIGNED, "HIGH", "BILLING", T);
            insert(customer, agent, "Something else", TicketStatus.ASSIGNED, "HIGH", "BILLING", T);

            assertThat(ids(list(ADMIN_LIST, admin,
                    "status", "ASSIGNED", "priority", "HIGH", "category", "BILLING",
                    "assigneeId", agent.getId().toString(), "reporterId", customer.getId().toString(),
                    "search", "card", "aiStatus", "PENDING")))
                    .containsExactly(match);
            assertThat(ids(list(ADMIN_LIST, admin, "status", "ASSIGNED", "priority", "HIGH"))).hasSize(5);
            assertThat(ids(list(ADMIN_LIST, admin, "status", "ASSIGNED", "aiStatus", "FAILED"))).isEmpty();
        }

        @Test
        void agentAndCustomerFiltersCombineWithAnd() throws Exception {
            long match = insert(customer, agent, "Printer jam", TicketStatus.ASSIGNED, "HIGH", "BUG", T);
            insert(customer, agent, "Printer jam", TicketStatus.ASSIGNED, "LOW", "BUG", T);
            insert(customer, agent, "Printer jam", TicketStatus.RESOLVED, "HIGH", "BUG", T);
            insert(customer, agent, "Other thing", TicketStatus.ASSIGNED, "HIGH", "BUG", T);

            assertThat(ids(list(AGENT_LIST, agent,
                    "status", "ASSIGNED", "priority", "HIGH", "category", "BUG", "search", "printer")))
                    .containsExactly(match);
            assertThat(ids(list(CUSTOMER_LIST, customer, "status", "RESOLVED", "search", "printer"))).hasSize(1);
            assertThat(ids(list(CUSTOMER_LIST, customer, "status", "RESOLVED", "search", "other"))).isEmpty();
        }

        @Test
        void cursorWalksAllTicketsWithIdenticalTimestampsWithoutGapsOrDuplicates() throws Exception {
            List<Long> inserted = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                inserted.add(insert(customer, "Same time " + i));
            }

            List<Long> seen = walk(ADMIN_LIST, admin);

            assertThat(seen).doesNotHaveDuplicates();
            assertThat(seen).containsExactlyElementsOf(newestFirst(inserted));
        }

        @Test
        void cursorWalksMixedTimestampsInCreatedAtThenIdOrder() throws Exception {
            List<long[]> inserted = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                Instant createdAt = T.plusSeconds((i * 7L) % 4);
                long id = insert(customer, null, "Mixed " + i, TicketStatus.OPEN, null, null, createdAt);
                inserted.add(new long[] { id, createdAt.getEpochSecond() });
            }
            List<Long> expected = inserted.stream()
                    .sorted((a, b) -> a[1] != b[1] ? Long.compare(b[1], a[1]) : Long.compare(b[0], a[0]))
                    .map(pair -> pair[0])
                    .toList();

            List<Long> seen = walk(ADMIN_LIST, admin);

            assertThat(seen).containsExactlyElementsOf(expected);
        }

        @Test
        void cursorKeepsScopeAndFiltersOnEveryPage() throws Exception {
            List<Long> mine = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                mine.add(insert(customer, "Mine " + i));
                insert(otherCustomer, "Theirs " + i);
                insert(customer, null, "Closed " + i, TicketStatus.CLOSED, null, null, T);
            }

            List<Long> seen = walk(CUSTOMER_LIST, customer, "status", "OPEN");

            assertThat(seen).containsExactlyElementsOf(newestFirst(mine));
        }

        @ParameterizedTest
        @CsvSource({
                "/api/tickets/mine, CUSTOMER", "/api/tickets/agent, AGENT",
                "/api/tickets/admin, ADMIN", "/api/tickets/admin, SUB_ADMIN"
        })
        void sizeBoundariesAreTenAndOneHundred(String path, Role role) throws Exception {
            list(path, actor(role), "size", "9").andExpect(status().isBadRequest());
            list(path, actor(role), "size", "10").andExpect(status().isOk());
            list(path, actor(role), "size", "100").andExpect(status().isOk());
            list(path, actor(role), "size", "101").andExpect(status().isBadRequest());
        }

        @Test
        void defaultPageSizeIsTwenty() throws Exception {
            for (int i = 0; i < 25; i++) {
                insert(customer, "Ticket " + i);
            }

            list(ADMIN_LIST, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(20))
                    .andExpect(jsonPath("$.hasNext").value(true))
                    .andExpect(jsonPath("$.nextCursor").isNotEmpty());
        }

        @Test
        void sizeOneHundredReturnsEverythingOnOnePage() throws Exception {
            for (int i = 0; i < 25; i++) {
                insert(customer, "Ticket " + i);
            }

            list(ADMIN_LIST, admin, "size", "100")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(25))
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.nextCursor").isEmpty());
        }

        @Test
        void pageExactlyFullHasNoNextPage() throws Exception {
            for (int i = 0; i < 10; i++) {
                insert(customer, "Ticket " + i);
            }

            list(ADMIN_LIST, admin, "size", "10")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(10))
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.nextCursor").isEmpty());
        }

        @Test
        void emptyListHasNoNextPage() throws Exception {
            list(ADMIN_LIST, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isEmpty())
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.nextCursor").isEmpty());
        }

        @ParameterizedTest
        @CsvSource({
                "cursor, not-a-cursor!!", "cursor, Z2FyYmFnZQ", "cursor, MjAyNi0wMS0wMVQxMDowMDowMFp8MA",
                "cursor, bm90LWEtZGF0ZXwx", "size, 0", "size, -1", "size, 1000", "size, abc",
                "status, FOO", "priority, FOO", "category, FOO", "aiStatus, FOO", "reporterId, 0", "assigneeId, -5"
        })
        void invalidAdminListParametersReturn400(String name, String value) throws Exception {
            list(ADMIN_LIST, admin, name, value).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @CsvSource({ "cursor, not-a-cursor!!", "size, 0", "size, 1000", "status, FOO" })
        void invalidCustomerListParametersReturn400(String name, String value) throws Exception {
            list(CUSTOMER_LIST, customer, name, value).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @CsvSource({ "cursor, not-a-cursor!!", "size, 0", "size, 1000", "priority, FOO", "category, FOO" })
        void invalidAgentListParametersReturn400(String name, String value) throws Exception {
            list(AGENT_LIST, agent, name, value).andExpect(status().isBadRequest());
        }

        @Test
        void reassignedTicketMovesBetweenAgentLists() throws Exception {
            long id = assignedTicket();
            assertThat(ids(list(AGENT_LIST, agent))).containsExactly(id);
            assertThat(ids(list(AGENT_LIST, otherAgent))).isEmpty();

            assign(id, otherAgent.getId(), 1, admin).andExpect(status().isOk());

            assertThat(ids(list(AGENT_LIST, agent))).isEmpty();
            assertThat(ids(list(AGENT_LIST, otherAgent))).containsExactly(id);
        }

        @ParameterizedTest
        @CsvSource({ "%, 100% uptime", "_, snake_case", "!, Hello!", "'%_', 50%_off" })
        void wildcardCharactersAreSearchedLiterally(String search, String matchingTitle) throws Exception {
            long match = insert(customer, matchingTitle);
            insert(customer, "Login fails");
            insert(customer, "snakeXcase");

            assertThat(ids(list(ADMIN_LIST, admin, "search", search))).containsExactly(match);
            assertThat(ids(list(CUSTOMER_LIST, customer, "search", search))).containsExactly(match);
        }

        @Test
        void searchIsCaseInsensitiveAndMatchesDescription() throws Exception {
            long byTitle = insert(customer, "LOGIN fails");
            long byDescription = insert(customer, "Unrelated");
            jdbcTemplate.update("update tickets set description = 'cannot login at all' where id = ?", byDescription);
            insert(customer, "Billing");

            assertThat(ids(list(ADMIN_LIST, admin, "search", "Login")))
                    .containsExactlyInAnyOrder(byTitle, byDescription);
        }
    }

    @Nested
    class AccessControl {

        @ParameterizedTest
        @CsvSource({
                "resolve, ASSIGNED, CUSTOMER", "close, ASSIGNED, AGENT",
                "reject-resolve, RESOLVED, AGENT", "reject-resolve, RESOLVED, ADMIN",
                "reject-resolve, RESOLVED, SUB_ADMIN",
                "reopen, CLOSED, CUSTOMER", "reopen, CLOSED, AGENT"
        })
        void statusChangesAreForbiddenForOtherRoles(String action, TicketStatus current, Role role) throws Exception {
            long id = assignedTicket();
            setStatus(id, current);

            act(action, id, actor(role)).andExpect(status().isForbidden());

            assertThat(statusOf(id)).isEqualTo(current.name());
            assertThat(actions(id)).hasSize(3);
        }

        @Test
        void customerCannotUseStaffOrAgentEndpoints() throws Exception {
            long id = createTicket(customer);

            send(post("/api/tickets/admin"), customer, adminCreate(customer.getId()))
                    .andExpect(status().isForbidden());
            assign(id, agent.getId(), 0, customer).andExpect(status().isForbidden());
            send(get("/api/tickets/{id}/actions", id), customer).andExpect(status().isForbidden());

            assertThat(ticketCount(customer)).isEqualTo(1);
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = { "AGENT", "ADMIN", "SUB_ADMIN" })
        void onlyCustomersUseTheCustomerCreateEndpoint(Role role) throws Exception {
            createAs(actor(role), "Not allowed").andExpect(status().isForbidden());

            assertThat(allTickets()).isZero();
        }

        @Test
        void agentCannotUseStaffOrCustomerEndpoints() throws Exception {
            long id = createTicket(customer);

            send(post("/api/tickets/admin"), agent, adminCreate(customer.getId())).andExpect(status().isForbidden());
            assign(id, agent.getId(), 0, agent).andExpect(status().isForbidden());
            send(get("/api/tickets/{id}/actions", id), agent).andExpect(status().isForbidden());

            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @CsvSource({
                "POST, /api/tickets", "POST, /api/tickets/admin", "PATCH, /api/tickets/1/assign",
                "GET, /api/tickets/1", "GET, /api/tickets/1/actions",
                "PATCH, /api/tickets/1/resolve", "PATCH, /api/tickets/1/close",
                "PATCH, /api/tickets/1/reject-resolve",
                "PATCH, /api/tickets/1/reopen", "PATCH, /api/tickets/1/priority", "PATCH, /api/tickets/1/category",
                "GET, /api/tickets/mine", "GET, /api/tickets/agent", "GET, /api/tickets/admin"
        })
        void everyEndpointRequiresAuthentication(String method, String path) throws Exception {
            mockMvc.perform(request(HttpMethod.valueOf(method), path)
                    .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    class TicketQueryCounter {

        private static final String ADMIN_LIST = "/api/tickets/admin";

        private void insert(User reporter, User assignee, String title) {
            jdbcTemplate.update("""
                    insert into tickets (title, description, reporter_id, assignee_id, status, ai_status)
                    values (?, 'Details', ?, ?, ?, 'PENDING')
                    """, title, reporter.getId(), assignee == null ? null : assignee.getId(),
                    assignee == null ? TicketStatus.OPEN.name() : TicketStatus.ASSIGNED.name());
        }

        private ResultActions fetchAdminTickets() throws Exception {
            return send(get(ADMIN_LIST), admin);
        }

        private long assignedTicketWithTags(int tagCount) throws Exception {
            long id = createTicket(customer);
            jdbcTemplate.update("update tickets set assignee_id = ?, status = 'ASSIGNED' where id = ?",
                    agent.getId(), id);
            for (int i = 1; i <= tagCount; i++) {
                Long tagId = jdbcTemplate.queryForObject("insert into tags (name) values (?) returning id",
                        Long.class, "tag_" + i);
                jdbcTemplate.update("insert into ticket_tags (ticket_id, tag_id, added_by) values (?, ?, ?)",
                        id, tagId, admin.getId());
            }
            return id;
        }

        private Statistics clearedStatistics() {
            Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            statistics.clear();
            return statistics;
        }

        @ParameterizedTest
        @ValueSource(ints = { 1, 5 })
        void staffGetByIdRunsThreeQueriesWhateverTheNumberOfTags(int tagCount) throws Exception {
            long id = assignedTicketWithTags(tagCount);
            Statistics statistics = clearedStatistics();

            send(get("/api/tickets/{id}", id), admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.assignee.id").value(agent.getId()))
                    .andExpect(jsonPath("$.tags.length()").value(tagCount));

            assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
        }

        @Test
        void customerGetByIdRunsTwoQueriesAndNoTagQuery() throws Exception {
            long id = assignedTicketWithTags(3);
            Statistics statistics = clearedStatistics();

            send(get("/api/tickets/{id}", id), customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tags.length()").value(0));

            assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        }

        @Test
        void changeCategoryRunsFiveQueries() throws Exception {
            long id = assignedTicketWithTags(2);
            Statistics statistics = clearedStatistics();

            changeField("category", id, "BILLING", 0L, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.staffInfo.category").value("BILLING"))
                    .andExpect(jsonPath("$.tags.length()").value(2));

            assertThat(statistics.getPrepareStatementCount()).isEqualTo(5);
        }

        @Test
        void adminListRunsOneQuery() throws Exception {
            List<User> customers = new ArrayList<>();
            for (int i = 1; i <= 5; i++) {
                customers.add(save("Customer " + i, "customer" + i + "@example.com", Role.CUSTOMER));
            }
            List<User> agents = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                agents.add(save("Agent " + i, "agent" + i + "@example.com", Role.AGENT));
            }
            for (int i = 0; i < 20; i++) {
                insert(customers.get(i % customers.size()), agents.get(i % agents.size()), "Ticket " + i);
            }

            Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            statistics.clear();

            fetchAdminTickets().andExpect(status().isOk());

            assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        }
    }
}

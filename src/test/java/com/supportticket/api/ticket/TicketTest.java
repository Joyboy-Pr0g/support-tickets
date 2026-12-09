package com.supportticket.api.ticket;

import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.ticket.entity.TicketStatus;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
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
import java.util.ArrayList;
import java.util.Base64;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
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

    @Autowired MockMvc mockMvc;
    @Autowired JsonMapper jsonMapper;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbcTemplate;

    private User admin;
    private User subAdmin;
    private User agent;
    private User otherAgent;
    private User customer;
    private User otherCustomer;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("TRUNCATE ticket_actions, tickets, refresh_tokens, users CASCADE");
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
                    .andExpect(header().exists("Location"))
                    .andExpect(jsonPath("$.title").value("Login fails"))
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.aiStatus").doesNotExist())
                    .andExpect(jsonPath("$.aiSummary").doesNotExist());
            long id = body(result).get("id").asLong();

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
        @EnumSource(value = TicketStatus.class, names = {"ASSIGNED", "RESOLVED"})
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
        @CsvSource({"'', ok, title", "'   ', ok, title", "ok, '', description", "ok, '  ', description"})
        void blankFieldsAreRejected(String title, String description, String field) throws Exception {
            send(post("/api/tickets"), customer, Map.of("title", title, "description", description))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + field).exists());
        }

        @ParameterizedTest
        @CsvSource({"200, 500, 201", "201, 500, 400", "200, 501, 400"})
        void lengthLimits(int titleLength, int descriptionLength, int expected) throws Exception {
            send(post("/api/tickets"), customer,
                    Map.of("title", "t".repeat(titleLength), "description", "d".repeat(descriptionLength)))
                    .andExpect(status().is(expected));
        }

        @ParameterizedTest
        @ValueSource(strings = {"status", "priority", "reporterId", "aiStatus"})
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
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void createsForCustomerAndRecordsStaffAsActor(Role role) throws Exception {
            User staff = actor(role);

            JsonNode created = body(send(post("/api/tickets/admin"), staff, adminCreate(customer.getId()))
                    .andExpect(status().isCreated())
                    .andExpect(header().exists("Location"))
                    .andExpect(jsonPath("$.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.reporter.email").value("customer@example.com"))
                    .andExpect(jsonPath("$.assignee").isEmpty())
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.priority").value("HIGH"))
                    .andExpect(jsonPath("$.category").value("BILLING"))
                    .andExpect(jsonPath("$.aiStatus").value("PENDING"))
                    .andExpect(jsonPath("$.aiSummary").isEmpty())
                    .andExpect(jsonPath("$.aiSuggestedPriority").isEmpty())
                    .andExpect(jsonPath("$.aiSuggestedCategory").isEmpty()));

            List<Map<String, Object>> actions = actions(created.get("id").asLong());
            assertThat(actions).hasSize(1);
            assertThat(actions.get(0).get("action")).isEqualTo("CREATED");
            assertThat(actedBy(actions.get(0))).isEqualTo(staff.getId());
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"AGENT", "ADMIN", "SUB_ADMIN"})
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
        @ValueSource(strings = {"title", "description", "priority", "category", "reporterId"})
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

            send(get("/api/tickets/{id}/customer", id), customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.reporter").doesNotExist())
                    .andExpect(jsonPath("$.aiStatus").doesNotExist());
        }

        @Test
        void otherCustomerGets404IdenticalToMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode foreign = withoutInstance(send(get("/api/tickets/{id}/customer", id), otherCustomer)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(send(get("/api/tickets/{id}/customer", Long.MAX_VALUE), otherCustomer)
                    .andExpect(status().isNotFound()));

            assertThat(foreign).isEqualTo(missing);
        }

        @Test
        void agentGets404ForUnassignedTicketIdenticalToMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode unassigned = withoutInstance(send(get("/api/tickets/{id}/agent", id), agent)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(send(get("/api/tickets/{id}/agent", Long.MAX_VALUE), agent)
                    .andExpect(status().isNotFound()));

            assertThat(unassigned).isEqualTo(missing);
        }

        @Test
        void assignedAgentSeesTheTicketButOtherAgentsDoNot() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());

            send(get("/api/tickets/{id}/agent", id), agent)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.status").value("ASSIGNED"))
                    .andExpect(jsonPath("$.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.aiStatus").doesNotExist());

            send(get("/api/tickets/{id}/agent", id), otherAgent).andExpect(status().isNotFound());
        }

        @Test
        void agentLosesAccessAfterReassignment() throws Exception {
            long id = createTicket(customer);
            assign(id, agent.getId(), 0, admin).andExpect(status().isOk());
            assign(id, otherAgent.getId(), version(id), admin).andExpect(status().isOk());

            send(get("/api/tickets/{id}/agent", id), agent).andExpect(status().isNotFound());
            send(get("/api/tickets/{id}/agent", id), otherAgent).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void staffSeeAnyTicket(Role role) throws Exception {
            long id = createTicket(customer);

            send(get("/api/tickets/{id}/admin", id), actor(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reporter.id").value(customer.getId()))
                    .andExpect(jsonPath("$.aiStatus").value("PENDING"));
        }

        @Test
        void staffGet404ForMissingTicket() throws Exception {
            send(get("/api/tickets/{id}/admin", Long.MAX_VALUE), admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }
    }

    @Nested
    class Assign {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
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
            send(get("/api/tickets/{id}/admin", id), admin)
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
        @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED"})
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

        @ParameterizedTest
        @ValueSource(strings = {"version", "assigneeId"})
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
        @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED"})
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
        @EnumSource(value = TicketStatus.class, names = {"OPEN", "ASSIGNED", "RESOLVED"})
        void staffCloseFromAnyActiveStatus(TicketStatus current) throws Exception {
            long id = createTicket(customer);
            setStatus(id, current);

            act("close/admin", id, admin)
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

            act("close/admin", id, subAdmin).andExpect(status().isOk());

            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.CLOSED, subAdmin);
        }

        @Test
        void closingTwiceIsRejected() throws Exception {
            long id = createTicket(customer);
            act("close/admin", id, admin).andExpect(status().isOk());

            act("close/admin", id, admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Ticket is already closed"));

            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void unknownTicketIsNotFound() throws Exception {
            act("close/admin", Long.MAX_VALUE, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Ticket not found"));
        }

        @Test
        void closingFreesALimitSlot() throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);
            createAs(customer, "Fourth").andExpect(status().isConflict());

            act("close/admin", first, admin).andExpect(status().isOk());

            createAs(customer, "Fourth").andExpect(status().isCreated());
        }

        @RepeatedTest(3)
        void parallelClosesRecordOneAction() throws Exception {
            long id = assignedTicket();

            List<Integer> statuses = runTogether(2, () -> act("close/admin", id, admin));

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

            act("close/customer", id, customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CLOSED"))
                    .andExpect(jsonPath("$.assignee").doesNotExist())
                    .andExpect(jsonPath("$.reporter").doesNotExist());

            assertThat(statusOf(id)).isEqualTo("CLOSED");
            assertLastStatusChange(id, TicketStatus.ASSIGNED, TicketStatus.CLOSED, customer);
        }

        @Test
        void otherCustomerGetsSameNotFoundAsMissingTicket() throws Exception {
            long id = createTicket(customer);

            ObjectNode foreign = withoutInstance(act("close/customer", id, otherCustomer)
                    .andExpect(status().isNotFound()));
            ObjectNode missing = withoutInstance(act("close/customer", Long.MAX_VALUE, otherCustomer)
                    .andExpect(status().isNotFound()));

            assertThat(foreign).isEqualTo(missing);
            assertThat(statusOf(id)).isEqualTo("OPEN");
            assertThat(actions(id)).hasSize(1);
        }

        @Test
        void closingTwiceIsRejected() throws Exception {
            long id = createTicket(customer);
            act("close/customer", id, customer).andExpect(status().isOk());

            act("close/customer", id, customer)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Ticket is already closed"));

            assertThat(actions(id)).hasSize(2);
        }

        @Test
        void closingFreesALimitSlot() throws Exception {
            long first = createTicket(customer);
            createTicket(customer);
            createTicket(customer);

            act("close/customer", first, customer).andExpect(status().isOk());

            createAs(customer, "Fourth").andExpect(status().isCreated());
        }
    }

    @Nested
    class RejectResolve {

        @Test
        void reporterRejectsResolutionAndTicketGoesBackToSameAgent() throws Exception {
            long id = resolvedTicket();

            act("reject-resolve", id, customer)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ASSIGNED"));

            assertThat(statusOf(id)).isEqualTo("ASSIGNED");
            assertThat(assigneeOf(id)).isEqualTo(agent.getId());
            assertLastStatusChange(id, TicketStatus.RESOLVED, TicketStatus.ASSIGNED, customer);

            act("resolve", id, agent).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = {"OPEN", "ASSIGNED", "CLOSED"})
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
            act("close/admin", id, admin).andExpect(status().isOk());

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
            act("close/admin", id, admin).andExpect(status().isOk());

            act("reopen", id, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OPEN"));

            assertLastStatusChange(id, TicketStatus.CLOSED, TicketStatus.OPEN, subAdmin);
        }

        @Test
        void disabledAssigneeIsDroppedAndTicketGoesBackToOpen() throws Exception {
            long id = assignedTicket();
            act("close/admin", id, admin).andExpect(status().isOk());
            disable(agent);

            act("reopen", id, admin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.assignee").isEmpty());

            assertThat(assigneeOf(id)).isNull();
            assertLastStatusChange(id, TicketStatus.CLOSED, TicketStatus.OPEN, admin);
        }

        @ParameterizedTest
        @EnumSource(value = TicketStatus.class, names = {"OPEN", "ASSIGNED", "RESOLVED"})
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
                    .andExpect(jsonPath("$.priority").value("HIGH"))
                    .andExpect(jsonPath("$.version").value(1));
            assertLastAction(id, "PRIORITY_CHANGED", null, "HIGH", admin);

            changeField("priority", id, "CRITICAL", 1L, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.priority").value("CRITICAL"))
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
        @CsvSource(value = {"NULL, 0", "HIGH, NULL", "URGENT, 0"}, nullValues = "NULL")
        void invalidRequestIsRejected(String priority, Long version) throws Exception {
            long id = createTicket(customer);

            changeField("priority", id, priority, version, admin).andExpect(status().isBadRequest());

            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"CUSTOMER", "AGENT"})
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
                    .andExpect(jsonPath("$.category").value("BILLING"))
                    .andExpect(jsonPath("$.version").value(1));
            assertLastAction(id, "CATEGORY_CHANGED", null, "BILLING", admin);

            changeField("category", id, "BUG", 1L, subAdmin)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.category").value("BUG"))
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
        @CsvSource(value = {"NULL, 0", "BILLING, NULL", "SHIPPING, 0"}, nullValues = "NULL")
        void invalidRequestIsRejected(String category, Long version) throws Exception {
            long id = createTicket(customer);

            changeField("category", id, category, version, admin).andExpect(status().isBadRequest());

            assertThat(version(id)).isZero();
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"CUSTOMER", "AGENT"})
        void onlyStaffCanChangeCategory(Role role) throws Exception {
            long id = assignedTicket();

            changeField("category", id, "BILLING", 1L, actor(role)).andExpect(status().isForbidden());

            assertThat(version(id)).isEqualTo(1);
        }
    }

    @Nested
    class AccessControl {

        @ParameterizedTest
        @CsvSource({
                "resolve, ASSIGNED, CUSTOMER", "resolve, ASSIGNED, ADMIN", "resolve, ASSIGNED, SUB_ADMIN",
                "close/admin, ASSIGNED, CUSTOMER", "close/admin, ASSIGNED, AGENT",
                "close/customer, ASSIGNED, AGENT", "close/customer, ASSIGNED, ADMIN",
                "close/customer, ASSIGNED, SUB_ADMIN",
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
            send(get("/api/tickets/{id}/admin", id), customer).andExpect(status().isForbidden());
            assign(id, agent.getId(), 0, customer).andExpect(status().isForbidden());
            send(get("/api/tickets/{id}/agent", id), customer).andExpect(status().isForbidden());

            assertThat(ticketCount(customer)).isEqualTo(1);
            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"AGENT", "ADMIN", "SUB_ADMIN"})
        void onlyCustomersUseTheCustomerCreateEndpoint(Role role) throws Exception {
            createAs(actor(role), "Not allowed").andExpect(status().isForbidden());

            assertThat(allTickets()).isZero();
        }

        @Test
        void agentCannotUseStaffOrCustomerEndpoints() throws Exception {
            long id = createTicket(customer);

            send(post("/api/tickets/admin"), agent, adminCreate(customer.getId())).andExpect(status().isForbidden());
            send(get("/api/tickets/{id}/admin", id), agent).andExpect(status().isForbidden());
            assign(id, agent.getId(), 0, agent).andExpect(status().isForbidden());
            send(get("/api/tickets/{id}/customer", id), agent).andExpect(status().isForbidden());

            assertThat(actions(id)).hasSize(1);
        }

        @ParameterizedTest
        @CsvSource({
                "POST, /api/tickets", "POST, /api/tickets/admin", "PATCH, /api/tickets/1/assign",
                "GET, /api/tickets/1/admin", "GET, /api/tickets/1/agent", "GET, /api/tickets/1/customer",
                "PATCH, /api/tickets/1/resolve", "PATCH, /api/tickets/1/close/admin",
                "PATCH, /api/tickets/1/close/customer", "PATCH, /api/tickets/1/reject-resolve",
                "PATCH, /api/tickets/1/reopen", "PATCH, /api/tickets/1/priority", "PATCH, /api/tickets/1/category"
        })
        void everyEndpointRequiresAuthentication(String method, String path) throws Exception {
            mockMvc.perform(request(HttpMethod.valueOf(method), path)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
    }
}

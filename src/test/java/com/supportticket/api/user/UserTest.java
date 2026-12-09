package com.supportticket.api.user;

import com.supportticket.api.auth.repository.RefreshTokenRepository;
import com.supportticket.api.auth.service.RefreshTokenService;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.user.config.AdminInitializer;
import com.supportticket.api.user.config.AdminProperties;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
import com.supportticket.api.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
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

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class UserTest {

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
    @Autowired RefreshTokenRepository refreshTokenRepository;
    @Autowired RefreshTokenService refreshTokenService;
    @Autowired UserService userService;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbcTemplate;

    private User admin;
    private User subAdmin;
    private User agent;
    private User customer;

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
        admin = save("Main Admin", "admin@example.com", Role.ADMIN);
        subAdmin = save("Sub Admin", "sub@example.com", Role.SUB_ADMIN);
        agent = save("Support Agent", "agent@example.com", Role.AGENT);
        customer = save("Regular Customer", "customer@example.com", Role.CUSTOMER);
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

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(user));
    }

    private ResultActions send(MockHttpServletRequestBuilder builder, User as) throws Exception {
        return mockMvc.perform(builder.header("Authorization", bearer(as)));
    }

    private ResultActions send(MockHttpServletRequestBuilder builder, User as, Object body) throws Exception {
        String content = body instanceof String raw ? raw : jsonMapper.writeValueAsString(body);
        return send(builder.contentType(MediaType.APPLICATION_JSON).content(content), as);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return jsonMapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> newUser(String email, Object role) {
        return Map.of("fullName", "New User", "email", email, "role", role);
    }

    @Nested
    class AccessControl {

        @ParameterizedTest
        @CsvSource({
                "POST, /api/users",
                "GET, /api/users",
                "GET, /api/users/1",
                "GET, /api/users/me",
                "PUT, /api/users/me",
                "PATCH, /api/users/1/role",
                "PATCH, /api/users/1/disable",
                "PATCH, /api/users/1/enable"
        })
        void everyEndpointRequiresAuthentication(String method, String path) throws Exception {
            mockMvc.perform(request(HttpMethod.valueOf(method), path)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"))
                    .andExpect(jsonPath("$.status").value(401));
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"CUSTOMER", "AGENT"})
        void nonAdminsCannotManageUsers(Role role) throws Exception {
            User me = actor(role);

            send(post("/api/users"), me, newUser("new@example.com", "CUSTOMER"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.title").value("Forbidden"));
            send(get("/api/users"), me).andExpect(status().isForbidden());
            send(get("/api/users/{id}", admin.getId()), me).andExpect(status().isForbidden());
            send(patch("/api/users/{id}/disable", customer.getId()), me).andExpect(status().isForbidden());
            send(patch("/api/users/{id}/enable", customer.getId()), me).andExpect(status().isForbidden());

            assertThat(userRepository.count()).isEqualTo(4);
            assertThat(reload(customer).isEnabled()).isTrue();
        }

        @Test
        void roleIsTakenFromDatabaseNotFromToken() throws Exception {
            String oldToken = bearer(subAdmin);
            subAdmin.setRole(Role.CUSTOMER);
            userRepository.saveAndFlush(subAdmin);

            mockMvc.perform(get("/api/users").header("Authorization", oldToken))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class Create {

        @ParameterizedTest
        @CsvSource({
                "ADMIN, CUSTOMER", "ADMIN, AGENT", "ADMIN, SUB_ADMIN",
                "SUB_ADMIN, CUSTOMER", "SUB_ADMIN, AGENT"
        })
        void createsAllowedRoles(Role creator, Role target) throws Exception {
            ResultActions result = send(post("/api/users"), actor(creator), newUser("new@example.com", target))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.user.fullName").value("New User"))
                    .andExpect(jsonPath("$.user.email").value("new@example.com"))
                    .andExpect(jsonPath("$.user.role").value(target.name()))
                    .andExpect(jsonPath("$.user.enabled").value(true))
                    .andExpect(jsonPath("$.user.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.user.updatedAt").isNotEmpty())
                    .andExpect(jsonPath("$.user.passwordHash").doesNotExist());

            User saved = userRepository.findByEmailIgnoreCase("new@example.com").orElseThrow();
            result.andExpect(header().string("Location", "/api/users/" + saved.getId()));
            assertThat(saved.getRole()).isEqualTo(target);
        }

        @Test
        void generatedPasswordIsHashedAndCanBeUsedToLogIn() throws Exception {
            String password = body(send(post("/api/users"), admin, newUser("new@example.com", "AGENT"))
                    .andExpect(status().isCreated())).get("password").asString();

            User saved = userRepository.findByEmailIgnoreCase("new@example.com").orElseThrow();
            assertThat(password).hasSizeGreaterThanOrEqualTo(8);
            assertThat(saved.getPasswordHash()).isNotEqualTo(password);
            assertThat(passwordEncoder.matches(password, saved.getPasswordHash())).isTrue();

            mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(jsonMapper.writeValueAsString(
                                    Map.of("email", "new@example.com", "password", password))))
                    .andExpect(status().isOk());
        }

        @Test
        void eachUserGetsADifferentPassword() throws Exception {
            String first = body(send(post("/api/users"), admin, newUser("a@example.com", "AGENT")))
                    .get("password").asString();
            String second = body(send(post("/api/users"), admin, newUser("b@example.com", "AGENT")))
                    .get("password").asString();

            assertThat(first).isNotEqualTo(second);
        }

        @Test
        void subAdminCannotCreateSubAdmin() throws Exception {
            send(post("/api/users"), subAdmin, newUser("new@example.com", "SUB_ADMIN"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Business rule violation"));

            assertThat(userRepository.existsByEmailIgnoreCase("new@example.com")).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void nobodyCanCreateAdmin(Role creator) throws Exception {
            send(post("/api/users"), actor(creator), newUser("new@example.com", "ADMIN"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.role").value("This role cannot be assigned"));

            assertThat(userRepository.existsByEmailIgnoreCase("new@example.com")).isFalse();
        }

        @Test
        void emailIsStoredInLowerCase() throws Exception {
            send(post("/api/users"), admin, newUser("New@Example.COM", "AGENT"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.user.email").value("new@example.com"));
        }

        @Test
        void duplicateEmailIsRejectedIgnoringCase() throws Exception {
            send(post("/api/users"), admin, newUser("CUSTOMER@example.com", "AGENT"))
                    .andExpect(status().isConflict());

            assertThat(userRepository.count()).isEqualTo(4);
        }

        @Test
        void emptyBodyReportsEveryRequiredField() throws Exception {
            send(post("/api/users"), admin, "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Validation error"))
                    .andExpect(jsonPath("$.errors.fullName").exists())
                    .andExpect(jsonPath("$.errors.email").exists())
                    .andExpect(jsonPath("$.errors.role").exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   ", "not-an-email", "@example.com"})
        void invalidEmailIsRejected(String email) throws Exception {
            send(post("/api/users"), admin, newUser(email, "AGENT"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.email").exists());
        }

        @Test
        void fullNameLengthIsLimitedTo100() throws Exception {
            Map<String, Object> request = new HashMap<>(newUser("new@example.com", "AGENT"));
            request.put("fullName", "a".repeat(101));
            send(post("/api/users"), admin, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.fullName").exists());

            request.put("fullName", "a".repeat(100));
            send(post("/api/users"), admin, request).andExpect(status().isCreated());
        }

        @Test
        void unknownRoleListsAllowedValues() throws Exception {
            send(post("/api/users"), admin, newUser("new@example.com", "BOSS"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(
                            "Invalid value 'BOSS'. Allowed values: CUSTOMER, AGENT, ADMIN, SUB_ADMIN"));
        }

        @Test
        void unknownFieldIsRejected() throws Exception {
            Map<String, Object> request = new HashMap<>(newUser("new@example.com", "AGENT"));
            request.put("enabled", false);

            send(post("/api/users"), admin, request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Unknown field 'enabled'"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "{", "[]"})
        void missingOrMalformedBodyIsRejected(String body) throws Exception {
            send(post("/api/users"), admin, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Malformed request"));
        }
    }

    @Nested
    class GetById {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void returnsUserWithoutPassword(Role role) throws Exception {
            send(get("/api/users/{id}", customer.getId()), actor(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(customer.getId()))
                    .andExpect(jsonPath("$.fullName").value("Regular Customer"))
                    .andExpect(jsonPath("$.email").value("customer@example.com"))
                    .andExpect(jsonPath("$.role").value("CUSTOMER"))
                    .andExpect(jsonPath("$.enabled").value(true))
                    .andExpect(jsonPath("$.passwordHash").doesNotExist())
                    .andExpect(jsonPath("$.password").doesNotExist());
        }

        @Test
        void unknownIdReturns404() throws Exception {
            send(get("/api/users/{id}", Long.MAX_VALUE), admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.title").value("Resource not found"));
        }

        @Test
        void nonNumericIdReturns400() throws Exception {
            send(get("/api/users/abc"), admin).andExpect(status().isBadRequest());
        }
    }

    @Nested
    class Listing {

        private JsonNode page(String... params) throws Exception {
            MockHttpServletRequestBuilder builder = get("/api/users");
            for (int i = 0; i < params.length; i += 2) {
                builder.param(params[i], params[i + 1]);
            }
            return body(send(builder, admin).andExpect(status().isOk()));
        }

        private List<Long> ids(JsonNode page) {
            List<Long> ids = new ArrayList<>();
            page.get("content").forEach(user -> ids.add(user.get("id").asLong()));
            return ids;
        }

        private List<Long> expectedOrder() {
            return userRepository.findAll().stream()
                    .sorted(Comparator.comparing(User::getCreatedAt).thenComparing(User::getId).reversed())
                    .map(User::getId)
                    .toList();
        }

        private List<Long> walk(String size, int maxPages) throws Exception {
            JsonNode page = page("size", size);
            List<Long> seen = new ArrayList<>(ids(page));
            for (int i = 1; page.get("hasNext").asBoolean(); i++) {
                assertThat(i).isLessThan(maxPages);
                page = page("size", size, "cursor", page.get("nextCursor").asString());
                seen.addAll(ids(page));
            }
            assertThat(page.get("nextCursor").isNull()).isTrue();
            return seen;
        }

        private void saveMany(int count) {
            for (int i = 0; i < count; i++) {
                save("Bulk " + i, "bulk" + i + "@example.com", Role.CUSTOMER);
            }
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void adminsCanListUsersWithoutPasswords(Role role) throws Exception {
            send(get("/api/users"), actor(role))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(4))
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.content[0].email").exists())
                    .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist());
        }

        @Test
        void newestUsersComeFirst() throws Exception {
            assertThat(ids(page())).containsExactlyElementsOf(expectedOrder());
        }

        @Test
        void defaultPageSizeIs20() throws Exception {
            saveMany(17);

            JsonNode page = page();

            assertThat(ids(page)).hasSize(20);
            assertThat(page.get("hasNext").asBoolean()).isTrue();
            assertThat(page.get("nextCursor").asString()).isNotBlank();
        }

        @Test
        void cursorVisitsEveryUserExactlyOnce() throws Exception {
            saveMany(21);

            assertThat(walk("10", 3)).containsExactlyElementsOf(expectedOrder());
        }

        @Test
        void cursorBreaksTiesOnIdWhenTimestampsAreEqual() throws Exception {
            saveMany(21);
            jdbcTemplate.update("update users set created_at = ?",
                    Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")));

            assertThat(walk("10", 3)).containsExactlyElementsOf(expectedOrder());
        }

        @Test
        void exactlyFullPageHasNoNextPage() throws Exception {
            saveMany(6);

            JsonNode page = page("size", "10");

            assertThat(ids(page)).hasSize(10);
            assertThat(page.get("hasNext").asBoolean()).isFalse();
        }

        @Test
        void filtersAreKeptAcrossPages() throws Exception {
            saveMany(12);
            JsonNode first = page("size", "10", "search", "bulk");
            JsonNode second = page("size", "10", "search", "bulk", "cursor", first.get("nextCursor").asString());

            assertThat(ids(first)).hasSize(10).doesNotContainAnyElementsOf(ids(second));
            assertThat(ids(second)).hasSize(2);
            assertThat(second.get("hasNext").asBoolean()).isFalse();
        }

        @ParameterizedTest
        @ValueSource(strings = {"support", "SUPPORT AGENT", "  Support  ", "agent@EXAMPLE"})
        void searchMatchesNameOrEmailIgnoringCase(String search) throws Exception {
            assertThat(ids(page("search", search))).containsExactly(agent.getId());
        }

        @Test
        void blankSearchIsIgnored() throws Exception {
            assertThat(ids(page("search", "   "))).hasSize(4);
        }

        @Test
        void searchWithoutMatchesReturnsEmptyPage() throws Exception {
            JsonNode page = page("search", "nobody");

            assertThat(ids(page)).isEmpty();
            assertThat(page.get("hasNext").asBoolean()).isFalse();
        }

        @ParameterizedTest
        @ValueSource(strings = {"%", "_"})
        void searchTreatsLikeWildcardsAsPlainText(String search) throws Exception {
            assertThat(ids(page("search", search))).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(Role.class)
        void filtersByRole(Role role) throws Exception {
            assertThat(ids(page("role", role.name()))).containsExactly(actor(role).getId());
        }

        @Test
        void filtersByEnabled() throws Exception {
            agent.setEnabled(false);
            userRepository.saveAndFlush(agent);

            assertThat(ids(page("enabled", "false"))).containsExactly(agent.getId());
            assertThat(ids(page("enabled", "true")))
                    .containsExactlyInAnyOrder(admin.getId(), subAdmin.getId(), customer.getId());
        }

        @Test
        void filtersAreCombinedWithAnd() throws Exception {
            assertThat(ids(page("search", "agent", "role", "AGENT", "enabled", "true")))
                    .containsExactly(agent.getId());
            assertThat(ids(page("search", "agent", "role", "CUSTOMER"))).isEmpty();
        }

        @ParameterizedTest
        @CsvSource({"size, 9", "size, 101", "size, abc", "role, BOSS", "enabled, maybe"})
        void invalidParameterIsRejected(String name, String value) throws Exception {
            send(get("/api/users").param(name, value), admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + name).exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"10", "100"})
        void pageSizeLimitsAreInclusive(String size) throws Exception {
            assertThat(ids(page("size", size))).hasSize(4);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "no-separator", "not-a-date|1", "2026-01-01T00:00:00Z|abc",
                "2026-01-01T00:00:00Z|0", "2026-01-01T00:00:00Z|-1", "2026-01-01T00:00:00Z|1|2"
        })
        void invalidCursorContentIsRejected(String value) throws Exception {
            String cursor = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8));

            send(get("/api/users").param("cursor", cursor), admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Invalid cursor"));
        }

        @Test
        void cursorThatIsNotBase64IsRejected() throws Exception {
            send(get("/api/users").param("cursor", "***"), admin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Invalid cursor"));
        }

        @Test
        void blankCursorReturnsFirstPage() throws Exception {
            assertThat(ids(page("cursor", ""))).hasSize(4);
        }
    }

    @Nested
    class Me {

        @ParameterizedTest
        @EnumSource(Role.class)
        void everyRoleCanReadItsOwnProfile(Role role) throws Exception {
            User me = actor(role);

            send(get("/api/users/me"), me)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(me.getId()))
                    .andExpect(jsonPath("$.email").value(me.getEmail()))
                    .andExpect(jsonPath("$.role").value(role.name()))
                    .andExpect(jsonPath("$.passwordHash").doesNotExist());
        }

        @ParameterizedTest
        @EnumSource(Role.class)
        void everyRoleCanUpdateOnlyItsOwnName(Role role) throws Exception {
            User me = actor(role);

            send(put("/api/users/me"), me, Map.of("fullName", "New Name"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(me.getId()))
                    .andExpect(jsonPath("$.fullName").value("New Name"));

            List<Long> renamed = userRepository.findAll().stream()
                    .filter(user -> user.getFullName().equals("New Name"))
                    .map(User::getId)
                    .toList();
            assertThat(renamed).containsExactly(me.getId());
        }

        @Test
        void updateKeepsOtherFieldsAndRefreshesUpdatedAt() throws Exception {
            User before = reload(customer);

            send(put("/api/users/me"), customer, Map.of("fullName", "New Name")).andExpect(status().isOk());

            User after = reload(customer);
            assertThat(after.getEmail()).isEqualTo(before.getEmail());
            assertThat(after.getRole()).isEqualTo(before.getRole());
            assertThat(after.getPasswordHash()).isEqualTo(before.getPasswordHash());
            assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
            assertThat(after.getUpdatedAt()).isAfter(before.getUpdatedAt());
        }

        @Test
        void updateResponseContainsTheNewUpdatedAt() throws Exception {
            Instant old = Instant.parse("2020-01-01T00:00:00Z");
            jdbcTemplate.update("update users set updated_at = ? where id = ?",
                    Timestamp.from(old), customer.getId());

            JsonNode response = body(send(put("/api/users/me"), customer, Map.of("fullName", "New Name"))
                    .andExpect(status().isOk()));

            assertThat(Instant.parse(response.get("updatedAt").asString())).isAfter(old);
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   "})
        void blankNameIsRejected(String name) throws Exception {
            send(put("/api/users/me"), customer, Map.of("fullName", name))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.fullName").exists());
        }

        @Test
        void missingNameIsRejected() throws Exception {
            send(put("/api/users/me"), customer, "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.fullName").exists());
        }

        @Test
        void tooLongNameIsRejected() throws Exception {
            send(put("/api/users/me"), customer, Map.of("fullName", "a".repeat(101)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.fullName").exists());
        }

        @ParameterizedTest
        @CsvSource({"role, SUB_ADMIN", "email, other@example.com", "enabled, false", "id, 1", "passwordHash, x"})
        void protectedFieldsCannotBeSent(String field, String value) throws Exception {
            send(put("/api/users/me"), customer, Map.of("fullName", "New Name", field, value))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Unknown field '" + field + "'"));

            assertThat(reload(customer).getFullName()).isEqualTo("Regular Customer");
        }
    }

    @Nested
    class ChangeRole {

        @ParameterizedTest
        @CsvSource({
                "ADMIN, CUSTOMER, AGENT, 200",
                "ADMIN, AGENT, SUB_ADMIN, 200",
                "ADMIN, SUB_ADMIN, AGENT, 200",
                "SUB_ADMIN, CUSTOMER, AGENT, 200",
                "SUB_ADMIN, CUSTOMER, SUB_ADMIN, 400",
                "SUB_ADMIN, SUB_ADMIN, AGENT, 400",
                "SUB_ADMIN, ADMIN, AGENT, 400",
                "ADMIN, ADMIN, AGENT, 400"
        })
        void followsRoleRules(Role actor, Role current, Role target, int expected) throws Exception {
            User other = save("Other", "other@example.com", current);

            send(patch("/api/users/{id}/role", other.getId()), actor(actor), Map.of("role", target))
                    .andExpect(status().is(expected));

            assertThat(reload(other).getRole()).isEqualTo(expected == 200 ? target : current);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"CUSTOMER", "AGENT"})
        void nonAdminsCannotChangeOtherUsersRole(Role role) throws Exception {
            User other = save("Other", "other@example.com", Role.CUSTOMER);

            send(patch("/api/users/{id}/role", other.getId()), actor(role), Map.of("role", "AGENT"))
                    .andExpect(status().isForbidden());

            assertThat(reload(other).getRole()).isEqualTo(Role.CUSTOMER);
        }

        @Test
        void unknownIdReturns404() throws Exception {
            send(patch("/api/users/{id}/role", Long.MAX_VALUE), admin, Map.of("role", "AGENT"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.title").value("Resource not found"));
        }

        @Test
        void nonNumericIdReturns400() throws Exception {
            send(patch("/api/users/abc/role"), admin, Map.of("role", "AGENT"))
                    .andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @CsvSource({
                "CUSTOMER, AGENT", "CUSTOMER, SUB_ADMIN",
                "AGENT, CUSTOMER", "AGENT, SUB_ADMIN"
        })
        void nonAdminsCannotChangeTheirOwnRole(Role current, Role target) throws Exception {
            User me = actor(current);

            ResultActions result = send(patch("/api/users/{id}/role", me.getId()), me, Map.of("role", target));

            assertThat(reload(me).getRole()).isEqualTo(current);
            result.andExpect(status().isForbidden());
        }

        @Test
        void lastAdminCannotRemoveTheirOwnAdminRole() throws Exception {
            send(patch("/api/users/{id}/role", admin.getId()), admin, Map.of("role", "CUSTOMER"))
                    .andExpect(status().isBadRequest());

            assertThat(reload(admin).getRole()).isEqualTo(Role.ADMIN);
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void adminRoleCannotBeAssigned(Role role) throws Exception {
            send(patch("/api/users/{id}/role", customer.getId()), actor(role), Map.of("role", "ADMIN"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.role").value("This role cannot be assigned"));

            assertThat(reload(customer).getRole()).isEqualTo(Role.CUSTOMER);
        }

        @Test
        void missingRoleIsRejected() throws Exception {
            send(patch("/api/users/{id}/role", customer.getId()), admin, "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.role").exists());
        }

        @Test
        void unknownRoleIsRejected() throws Exception {
            send(patch("/api/users/{id}/role", customer.getId()), admin, Map.of("role", "BOSS"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Malformed request"));
        }
    }

    @Nested
    class Status {

        private static final String CANNOT_TOGGLE_SELF = "ADMIN and SUB_ADMIN can not toggle their own account";
        private static final String CANNOT_TOGGLE_STAFF = "SUB_ADMIN can not toggle other ADMIN or SUB_ADMINs account";

        private ResultActions toggle(String action, Long id, User as) throws Exception {
            return send(patch("/api/users/{id}/" + action, id), as);
        }

        private void setEnabled(User user, boolean enabled) {
            user.setEnabled(enabled);
            userRepository.saveAndFlush(user);
        }

        private long enabledCount() {
            return userRepository.findAll().stream().filter(User::isEnabled).count();
        }

        @ParameterizedTest
        @CsvSource({
                "ADMIN, CUSTOMER", "ADMIN, AGENT", "ADMIN, SUB_ADMIN",
                "SUB_ADMIN, CUSTOMER", "SUB_ADMIN, AGENT"
        })
        void disablesOnlyTheTargetUser(Role actor, Role target) throws Exception {
            User user = actor(target);

            toggle("disable", user.getId(), actor(actor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(user.getId()))
                    .andExpect(jsonPath("$.enabled").value(false));

            assertThat(reload(user).isEnabled()).isFalse();
            assertThat(enabledCount()).isEqualTo(3);
        }

        @ParameterizedTest
        @CsvSource({
                "ADMIN, CUSTOMER", "ADMIN, AGENT", "ADMIN, SUB_ADMIN",
                "SUB_ADMIN, CUSTOMER", "SUB_ADMIN, AGENT"
        })
        void enablesADisabledUser(Role actor, Role target) throws Exception {
            User user = actor(target);
            setEnabled(user, false);

            toggle("enable", user.getId(), actor(actor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(user.getId()))
                    .andExpect(jsonPath("$.enabled").value(true));

            assertThat(reload(user).isEnabled()).isTrue();
            assertThat(enabledCount()).isEqualTo(4);
        }

        @ParameterizedTest
        @CsvSource({"disable, ADMIN", "disable, SUB_ADMIN", "enable, ADMIN", "enable, SUB_ADMIN"})
        void subAdminCannotChangeStatusOfAdminOrAnotherSubAdmin(String action, Role target) throws Exception {
            User other = target == Role.ADMIN ? admin : save("Other Sub", "other-sub@example.com", Role.SUB_ADMIN);
            boolean before = action.equals("disable");
            setEnabled(other, before);

            toggle(action, other.getId(), subAdmin)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Business rule violation"))
                    .andExpect(jsonPath("$.detail").value(CANNOT_TOGGLE_STAFF));

            assertThat(reload(other).isEnabled()).isEqualTo(before);
        }

        @ParameterizedTest
        @CsvSource({"disable, ADMIN", "disable, SUB_ADMIN", "enable, ADMIN", "enable, SUB_ADMIN"})
        void cannotChangeOwnStatus(String action, Role role) throws Exception {
            User me = actor(role);

            toggle(action, me.getId(), me)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(CANNOT_TOGGLE_SELF));

            assertThat(reload(me).isEnabled()).isTrue();
        }

        @ParameterizedTest
        @CsvSource({"disable, ADMIN", "disable, SUB_ADMIN", "enable, ADMIN", "enable, SUB_ADMIN"})
        void cannotChangeOwnStatusWhenIdIsOutsideLongCache(String action, Role role) throws Exception {
            long id = 1_000_000L;
            jdbcTemplate.update("update users set id = ? where id = ?", id, actor(role).getId());
            User me = userRepository.findById(id).orElseThrow();

            toggle(action, id, me)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(CANNOT_TOGGLE_SELF));

            assertThat(userRepository.findById(id).orElseThrow().isEnabled()).isTrue();
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void disablingTwiceReturns400(Role actor) throws Exception {
            toggle("disable", customer.getId(), actor(actor)).andExpect(status().isOk());

            toggle("disable", customer.getId(), actor(actor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("User is already disabled"));

            assertThat(reload(customer).isEnabled()).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void enablingAnEnabledUserReturns400(Role actor) throws Exception {
            toggle("enable", customer.getId(), actor(actor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("User is already enabled"));

            assertThat(reload(customer).isEnabled()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"disable", "enable"})
        void unknownIdReturns404(String action) throws Exception {
            toggle(action, Long.MAX_VALUE, admin)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.title").value("Resource not found"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"disable", "enable"})
        void nonNumericIdReturns400(String action) throws Exception {
            send(patch("/api/users/abc/" + action), admin).andExpect(status().isBadRequest());
        }

        @Test
        void disabledUserIsLockedOutUntilEnabledAgain() throws Exception {
            String accessToken = bearer(customer);
            String refreshToken = refreshTokenService.create(customer.getId());

            toggle("disable", customer.getId(), admin).andExpect(status().isOk());

            mockMvc.perform(get("/api/users/me").header("Authorization", accessToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Account is disabled"));
            mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                            .content(jsonMapper.writeValueAsString(Map.of("refreshToken", refreshToken))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.detail").value("Account is disabled"));

            toggle("enable", customer.getId(), admin).andExpect(status().isOk());

            mockMvc.perform(get("/api/users/me").header("Authorization", accessToken))
                    .andExpect(status().isOk());
        }

        @Test
        void deleteEndpointNoLongerExists() throws Exception {
            send(delete("/api/users/{id}", customer.getId()), admin)
                    .andExpect(status().isMethodNotAllowed());

            assertThat(userRepository.existsById(customer.getId())).isTrue();
        }
    }

    @Nested
    @ExtendWith(OutputCaptureExtension.class)
    class InitialAdmin {

        private static final String PASSWORD = "initial-admin-password";

        @BeforeEach
        void removeAdmin() {
            userRepository.delete(admin);
        }

        private void run(String email, String password) {
            new AdminInitializer(userRepository, new AdminProperties(email, password), userService, passwordEncoder)
                    .run(null);
        }

        @Test
        void createsAdminWithNormalizedEmailAndHashedPassword() {
            run(" Root@Example.com ", PASSWORD);

            User created = userRepository.findByEmailIgnoreCase("root@example.com").orElseThrow();
            assertThat(created.getEmail()).isEqualTo("root@example.com");
            assertThat(created.getRole()).isEqualTo(Role.ADMIN);
            assertThat(created.isEnabled()).isTrue();
            assertThat(passwordEncoder.matches(PASSWORD, created.getPasswordHash())).isTrue();
        }

        @Test
        void doesNotLogThePassword(CapturedOutput output) {
            run("root@example.com", PASSWORD);

            assertThat(userRepository.existsByRole(Role.ADMIN)).isTrue();
            assertThat(output.getAll()).doesNotContain(PASSWORD);
        }

        @Test
        void doesNothingWhenAnAdminExists() {
            run("root@example.com", PASSWORD);
            run("second@example.com", PASSWORD);

            assertThat(userRepository.existsByEmailIgnoreCase("root@example.com")).isTrue();
            assertThat(userRepository.existsByEmailIgnoreCase("second@example.com")).isFalse();
        }

        @ParameterizedTest
        @CsvSource({"'', password123", "root@example.com, ''", "'  ', password123", ", password123", "root@example.com,"})
        void doesNothingWhenCredentialsAreMissing(String email, String password) {
            run(email, password);

            assertThat(userRepository.existsByRole(Role.ADMIN)).isFalse();
        }

        @Test
        void doesNotPromoteExistingUserWithSameEmail() {
            run("customer@example.com", PASSWORD);

            assertThat(userRepository.existsByRole(Role.ADMIN)).isFalse();
            assertThat(reload(customer).getRole()).isEqualTo(Role.CUSTOMER);
            assertThat(reload(customer).getPasswordHash()).isEqualTo("hash");
        }
    }
}

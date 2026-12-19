package com.supportticket.api.tag;

import com.supportticket.api.common.exception.BusinessRuleException;
import com.supportticket.api.common.exception.DuplicateResourceException;
import com.supportticket.api.common.exception.GlobalExceptionHandler;
import com.supportticket.api.common.exception.ResourceNotFoundException;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.UserPrincipal;
import com.supportticket.api.tag.dto.request.CreateTagRequest;
import com.supportticket.api.tag.dto.response.TagResponse;
import com.supportticket.api.tag.service.TagService;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;

import jakarta.validation.Validator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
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
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class TagTest {

    private static final String JWT_SECRET = Base64.getEncoder()
            .encodeToString("test-only-secret-that-is-long-enough!!".getBytes(StandardCharsets.UTF_8));

    private static final long MISSING_ID = 999_999_999L;
    private static final String TAGS = "/api/tags";
    private static final String TAG = TAGS + "/{id}";
    private static final String RESTORE = TAG + "/restore";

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
    TagService tagService;

    @Autowired
    UserRepository userRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    Validator validator;

    @Autowired
    GlobalExceptionHandler exceptionHandler;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    JsonMapper jsonMapper;

    private User admin;
    private User subAdmin;
    private User agent;
    private User customer;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute(
                "TRUNCATE ticket_tags, tags, comment_history, comments, ticket_actions, tickets, refresh_tokens, users CASCADE");
        admin = userRepository.saveAndFlush(new User("Main Admin", "admin@example.com", "hash", Role.ADMIN));
        subAdmin = userRepository.saveAndFlush(new User("Sub Admin", "sub@example.com", "hash", Role.SUB_ADMIN));
        agent = userRepository.saveAndFlush(new User("Support Agent", "agent@example.com", "hash", Role.AGENT));
        customer = userRepository.saveAndFlush(new User("Customer", "customer@example.com", "hash", Role.CUSTOMER));
    }

    private TagResponse create(String name) {
        return tagService.create(new CreateTagRequest(name));
    }

    private TagResponse rename(Long id, String name) {
        return tagService.update(id, new CreateTagRequest(name));
    }

    private String storedName(Long id) {
        return jdbcTemplate.queryForObject("select name from tags where id = ?", String.class, id);
    }

    private Timestamp deletedAt(Long id) {
        return jdbcTemplate.queryForObject("select deleted_at from tags where id = ?", Timestamp.class, id);
    }

    private int tagRows() {
        return jdbcTemplate.queryForObject("select count(*) from tags", Integer.class);
    }

    private List<String> listedNames() {
        return tagService.list().content().stream().map(TagResponse::name).toList();
    }

    private long ticket() {
        return jdbcTemplate.queryForObject("""
                insert into tickets (title, description, reporter_id, assignee_id, status, ai_status)
                values ('Login fails', 'Details', ?, ?, 'ASSIGNED', 'PENDING')
                returning id
                """, Long.class, customer.getId(), agent.getId());
    }

    private void attach(long ticketId, Long tagId, User by) {
        jdbcTemplate.update("insert into ticket_tags (ticket_id, tag_id, added_by) values (?, ?, ?)",
                ticketId, tagId, by.getId());
    }

    private List<Map<String, Object>> ticketTagRows(Long tagId) {
        return jdbcTemplate.queryForList(
                "select id, ticket_id, tag_id, added_by, created_at from ticket_tags where tag_id = ? order by id",
                tagId);
    }

    private boolean violates(String name) {
        return !validator.validate(new CreateTagRequest(name)).isEmpty();
    }

    private User actor(Role role) {
        return switch (role) {
            case ADMIN -> admin;
            case SUB_ADMIN -> subAdmin;
            case AGENT -> agent;
            case CUSTOMER -> customer;
        };
    }

    private ResultActions call(MockHttpServletRequestBuilder request, Role as) throws Exception {
        return mockMvc.perform(request.header("Authorization",
                "Bearer " + jwtService.generateAccessToken(UserPrincipal.from(actor(as)))));
    }

    private String body(String name) {
        return jsonMapper.writeValueAsString(new CreateTagRequest(name));
    }

    private ResultActions postTag(String name, Role as) throws Exception {
        return call(post(TAGS).contentType(MediaType.APPLICATION_JSON).content(body(name)), as);
    }

    private ResultActions patchTag(Long id, String name, Role as) throws Exception {
        return call(patch(TAG, id).contentType(MediaType.APPLICATION_JSON).content(body(name)), as);
    }

    private ResultActions postRaw(String json, Role as) throws Exception {
        return call(post(TAGS).contentType(MediaType.APPLICATION_JSON).content(json), as);
    }

    private void assertConflict(Throwable thrown) {
        assertThat(thrown).isInstanceOf(DuplicateResourceException.class);
        assertThat(exceptionHandler.handleDuplicate((DuplicateResourceException) thrown).getStatus())
                .isEqualTo(HttpStatus.CONFLICT.value());
    }

    @Nested
    class Naming {

        @Test
        void nameIsTrimmedAndStoredLowercase() {
            TagResponse tag = create("  Billing Issue  ");

            assertThat(tag.name()).isEqualTo("billing_issue");
            assertThat(storedName(tag.id())).isEqualTo("billing_issue");
        }

        @Test
        void everySpaceBetweenWordsBecomesUnderscore() {
            TagResponse tag = create("Late Refund Request");

            assertThat(tag.name()).isEqualTo("late_refund_request");
            assertThat(storedName(tag.id())).isEqualTo("late_refund_request");
        }

        @ParameterizedTest
        @ValueSource(strings = {"billing  issue", "billing\tissue", "billing \t  issue"})
        void anyRunOfWhitespaceBecomesOneUnderscore(String name) {
            TagResponse tag = create(name);

            assertThat(tag.name()).isEqualTo("billing_issue");
            assertThat(storedName(tag.id())).isEqualTo("billing_issue");
        }

        @Test
        void extraSpacesDoNotCreateADuplicateTag() {
            create("billing issue");

            assertThatThrownBy(() -> create("billing   issue"))
                    .isInstanceOf(DuplicateResourceException.class)
                    .hasMessage("Tag 'billing_issue' already exists");
        }

        @Test
        void renamedNameIsTrimmedAndStoredLowercase() {
            TagResponse tag = create("billing");

            TagResponse renamed = rename(tag.id(), "  Refund REQUEST ");

            assertThat(renamed.name()).isEqualTo("refund_request");
            assertThat(storedName(tag.id())).isEqualTo("refund_request");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "      "})
        void blankNameIsRejected(String name) {
            assertThat(violates(name)).isTrue();
        }

        @Test
        void nullNameIsRejected() {
            assertThat(violates(null)).isTrue();
        }

        @Test
        void oneCharacterIsAccepted() {
            assertThat(violates("a")).isFalse();
            assertThat(create("A").name()).isEqualTo("a");
        }

        @Test
        void fiftyCharactersAreAccepted() {
            String name = "x".repeat(50);

            assertThat(violates(name)).isFalse();
            assertThat(storedName(create(name).id())).hasSize(50);
        }

        @Test
        void fiftyOneCharactersAreRejected() {
            assertThat(violates("x".repeat(51))).isTrue();
        }

        @Test
        void lengthIsMeasuredAfterTrimming() {
            String name = "  " + "x".repeat(50) + "  ";

            assertThat(violates(name)).isFalse();
            assertThat(storedName(create(name).id())).isEqualTo("x".repeat(50));
        }
    }

    @Nested
    class CreateDuplicates {

        @ParameterizedTest
        @ValueSource(strings = {"billing", "Billing", "BILLING", "  billing  ", " BiLLinG"})
        void nameMatchingAnActiveTagIsRejectedWith409(String name) {
            create("billing");

            Throwable thrown = catchThrowable(() -> create(name));

            assertConflict(thrown);
            assertThat(thrown).hasMessage("Tag 'billing' already exists");
            assertThat(tagRows()).isEqualTo(1);
        }

        @ParameterizedTest
        @ValueSource(strings = {"billing", "  BILLING "})
        void nameMatchingADeletedTagIsRejectedWith409AndPointsToRestore(String name) {
            TagResponse tag = create("billing");
            tagService.delete(tag.id());

            Throwable thrown = catchThrowable(() -> create(name));

            assertConflict(thrown);
            assertThat(thrown.getMessage())
                    .contains("billing")
                    .contains("deleted")
                    .contains("Restore")
                    .contains("id " + tag.id());
            assertThat(tagRows()).isEqualTo(1);
        }

        @Test
        void activeMatchMessageDoesNotMentionRestore() {
            create("billing");

            assertThatThrownBy(() -> create("billing"))
                    .isInstanceOf(DuplicateResourceException.class)
                    .message()
                    .doesNotContain("Restore");
        }
    }

    @Nested
    class Rename {

        @Test
        void renameIsSaved() {
            TagResponse tag = create("billing");

            rename(tag.id(), "payments");

            assertThat(storedName(tag.id())).isEqualTo("payments");
            assertThat(listedNames()).containsExactly("payments");
        }

        @Test
        void renameToActiveTakenNameIsRejectedWith409() {
            create("billing");
            TagResponse other = create("shipping");

            Throwable thrown = catchThrowable(() -> rename(other.id(), " Billing "));

            assertConflict(thrown);
            assertThat(thrown).hasMessage("Tag 'billing' already exists");
            assertThat(storedName(other.id())).isEqualTo("shipping");
        }

        @Test
        void renameToDeletedTakenNameIsRejectedWith409AndPointsToRestore() {
            TagResponse deleted = create("billing");
            tagService.delete(deleted.id());
            TagResponse other = create("shipping");

            Throwable thrown = catchThrowable(() -> rename(other.id(), "BILLING"));

            assertConflict(thrown);
            assertThat(thrown.getMessage()).contains("Restore").contains("id " + deleted.id());
            assertThat(storedName(other.id())).isEqualTo("shipping");
        }

        @Test
        void afterRenameTheOldNameIsFreeToCreate() {
            TagResponse tag = create("billing");
            rename(tag.id(), "payments");

            TagResponse reused = create("Billing");

            assertThat(reused.id()).isNotEqualTo(tag.id());
            assertThat(storedName(reused.id())).isEqualTo("billing");
            assertThat(listedNames()).containsExactly("billing", "payments");
        }

        @Test
        void afterRenameTheOldNameIsFreeToRenameInto() {
            TagResponse tag = create("billing");
            TagResponse other = create("shipping");
            rename(tag.id(), "payments");

            rename(other.id(), "billing");

            assertThat(storedName(other.id())).isEqualTo("billing");
        }

        @Test
        void renameKeepsTicketLinks() {
            TagResponse tag = create("billing");
            long ticketId = ticket();
            attach(ticketId, tag.id(), agent);

            rename(tag.id(), "payments");

            assertThat(ticketTagRows(tag.id())).singleElement()
                    .satisfies(row -> assertThat(row.get("ticket_id")).isEqualTo(ticketId));
        }

        @Test
        void renameOfMissingTagIsNotFound() {
            assertThatThrownBy(() -> rename(MISSING_ID, "anything"))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    class DeleteAndRestore {

        @Test
        void deleteMarksTheTagAndHidesItFromTheList() {
            TagResponse billing = create("billing");
            create("shipping");

            tagService.delete(billing.id());

            assertThat(deletedAt(billing.id())).isNotNull();
            assertThat(tagRows()).isEqualTo(2);
            assertThat(listedNames()).containsExactly("shipping");
        }

        @Test
        void restoreClearsTheMarkAndShowsItInTheListAgain() {
            TagResponse billing = create("billing");
            create("shipping");
            tagService.delete(billing.id());

            tagService.restore(billing.id());

            assertThat(deletedAt(billing.id())).isNull();
            assertThat(listedNames()).containsExactly("billing", "shipping");
        }

        @Test
        void deletingTwiceIsRejected() {
            TagResponse tag = create("billing");
            tagService.delete(tag.id());
            Timestamp firstDelete = deletedAt(tag.id());

            assertThatThrownBy(() -> tagService.delete(tag.id()))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(deletedAt(tag.id())).isEqualTo(firstDelete);
        }

        @Test
        void restoringAnActiveTagIsRejected() {
            TagResponse tag = create("billing");

            assertThatThrownBy(() -> tagService.restore(tag.id()))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(deletedAt(tag.id())).isNull();
        }

        @Test
        void restoringTwiceIsRejected() {
            TagResponse tag = create("billing");
            tagService.delete(tag.id());
            tagService.restore(tag.id());

            assertThatThrownBy(() -> tagService.restore(tag.id()))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(deletedAt(tag.id())).isNull();
        }

        @Test
        void tagCanBeDeletedAgainAfterRestore() {
            TagResponse tag = create("billing");
            tagService.delete(tag.id());
            tagService.restore(tag.id());

            tagService.delete(tag.id());

            assertThat(deletedAt(tag.id())).isNotNull();
        }

        @Test
        void deleteOfMissingTagIsNotFound() {
            assertThatThrownBy(() -> tagService.delete(MISSING_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        void restoreOfMissingTagIsNotFound() {
            assertThatThrownBy(() -> tagService.restore(MISSING_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    class TicketLinks {

        @Test
        void deletingATagDoesNotTouchTicketTagRows() {
            TagResponse tag = create("billing");
            attach(ticket(), tag.id(), agent);
            attach(ticket(), tag.id(), admin);
            List<Map<String, Object>> before = ticketTagRows(tag.id());

            tagService.delete(tag.id());

            assertThat(ticketTagRows(tag.id())).hasSize(2).isEqualTo(before);
        }

        @Test
        void restoringATagBringsItBackOnTheSameTickets() {
            TagResponse tag = create("billing");
            long first = ticket();
            long second = ticket();
            long untagged = ticket();
            attach(first, tag.id(), agent);
            attach(second, tag.id(), admin);
            List<Map<String, Object>> before = ticketTagRows(tag.id());

            tagService.delete(tag.id());
            tagService.restore(tag.id());

            List<Map<String, Object>> after = ticketTagRows(tag.id());
            assertThat(after).isEqualTo(before);
            assertThat(after).extracting(row -> row.get("ticket_id"))
                    .containsExactly(first, second)
                    .doesNotContain(untagged);
        }

        @Test
        void otherTagsOnTheSameTicketAreUntouched() {
            TagResponse billing = create("billing");
            TagResponse urgent = create("urgent");
            long ticketId = ticket();
            attach(ticketId, billing.id(), agent);
            attach(ticketId, urgent.id(), agent);
            List<Map<String, Object>> urgentBefore = ticketTagRows(urgent.id());

            tagService.delete(billing.id());

            assertThat(ticketTagRows(urgent.id())).isEqualTo(urgentBefore);
            assertThat(deletedAt(urgent.id())).isNull();
        }
    }
    @Nested
    class Http {

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN"})
        void staffAdminsCanManageTags(Role role) throws Exception {
            postTag(" Billing ", role)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.name").value("billing"))
                    .andExpect(jsonPath("$.deleted").value(false));
            Long id = jdbcTemplate.queryForObject("select id from tags where name = 'billing'", Long.class);

            postTag("Billing", role).andExpect(status().isConflict());
            patchTag(id, "Payments", role)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("payments"));
            call(delete(TAG, id), role).andExpect(status().isNoContent());
            call(patch(RESTORE, id), role).andExpect(status().isNoContent());
            call(get(TAGS), role).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].name").value("payments"));
        }

        @Test
        void createReturnsLocationOfTheNewTag() throws Exception {
            String json = postTag("billing", Role.ADMIN)
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            long id = jsonMapper.readTree(json).get("id").asLong();

            assertThat(storedName(id)).isEqualTo("billing");
            postTag("urgent", Role.ADMIN)
                    .andExpect(header().string("Location", matchesPattern("/api/tags/\\d+")));
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"AGENT", "CUSTOMER"})
        void othersCannotWriteTags(Role role) throws Exception {
            TagResponse tag = create("billing");
            TagResponse deleted = create("old");
            tagService.delete(deleted.id());

            postTag("urgent", role).andExpect(status().isForbidden());
            patchTag(tag.id(), "payments", role).andExpect(status().isForbidden());
            call(delete(TAG, tag.id()), role).andExpect(status().isForbidden());
            call(patch(RESTORE, deleted.id()), role).andExpect(status().isForbidden());

            assertThat(tagRows()).isEqualTo(2);
            assertThat(storedName(tag.id())).isEqualTo("billing");
            assertThat(deletedAt(tag.id())).isNull();
            assertThat(deletedAt(deleted.id())).isNotNull();
        }

        @ParameterizedTest
        @EnumSource(value = Role.class, names = {"ADMIN", "SUB_ADMIN", "AGENT"})
        void staffCanListTags(Role role) throws Exception {
            create("urgent");
            create("billing");
            tagService.delete(create("old").id());

            call(get(TAGS), role)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.content[0].name").value("billing"))
                    .andExpect(jsonPath("$.content[1].name").value("urgent"));
        }

        @Test
        void customerCannotListTags() throws Exception {
            create("billing");

            call(get(TAGS), Role.CUSTOMER).andExpect(status().isForbidden());
        }

        @Test
        void anonymousIsRejected() throws Exception {
            TagResponse tag = create("billing");

            mockMvc.perform(get(TAGS)).andExpect(status().isUnauthorized());
            mockMvc.perform(post(TAGS).contentType(MediaType.APPLICATION_JSON).content(body("urgent")))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(delete(TAG, tag.id())).andExpect(status().isUnauthorized());
            assertThat(deletedAt(tag.id())).isNull();
        }

        @Test
        void duplicateNamesReturn409() throws Exception {
            TagResponse billing = create("billing");
            TagResponse urgent = create("urgent");
            TagResponse old = create("old");
            tagService.delete(old.id());

            postTag("BILLING", Role.ADMIN)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Tag 'billing' already exists"));
            postTag("Old", Role.ADMIN)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            containsString("Restore it instead (id " + old.id() + ")")));
            patchTag(urgent.id(), " Billing", Role.SUB_ADMIN).andExpect(status().isConflict());
            patchTag(urgent.id(), "old", Role.SUB_ADMIN).andExpect(status().isConflict());

            assertThat(storedName(billing.id())).isEqualTo("billing");
            assertThat(storedName(urgent.id())).isEqualTo("urgent");
        }

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}"})
        void missingOrBlankNameReturns400(String json) throws Exception {
            postRaw(json, Role.ADMIN).andExpect(status().isBadRequest());

            assertThat(tagRows()).isZero();
        }

        @Test
        void nameLengthIsCheckedAfterTrimming() throws Exception {
            postTag("x".repeat(51), Role.ADMIN).andExpect(status().isBadRequest());
            postTag("  " + "y".repeat(50) + "  ", Role.ADMIN).andExpect(status().isCreated());
            TagResponse tag = create("billing");
            patchTag(tag.id(), "z".repeat(51), Role.ADMIN).andExpect(status().isBadRequest());
            patchTag(tag.id(), "   ", Role.ADMIN).andExpect(status().isBadRequest());

            assertThat(storedName(tag.id())).isEqualTo("billing");
        }

        @Test
        void deleteAndRestoreTwiceReturn400() throws Exception {
            TagResponse tag = create("billing");

            call(patch(RESTORE, tag.id()), Role.ADMIN).andExpect(status().isBadRequest());
            call(delete(TAG, tag.id()), Role.ADMIN).andExpect(status().isNoContent());
            call(delete(TAG, tag.id()), Role.ADMIN).andExpect(status().isBadRequest());
            call(patch(RESTORE, tag.id()), Role.ADMIN).andExpect(status().isNoContent());
            call(patch(RESTORE, tag.id()), Role.ADMIN).andExpect(status().isBadRequest());
        }

        @Test
        void missingTagReturns404() throws Exception {
            patchTag(MISSING_ID, "anything", Role.ADMIN).andExpect(status().isNotFound());
            call(delete(TAG, MISSING_ID), Role.ADMIN).andExpect(status().isNotFound());
            call(patch(RESTORE, MISSING_ID), Role.ADMIN).andExpect(status().isNotFound());
        }

        @Test
        void nonNumericIdReturns400() throws Exception {
            call(delete(TAG, "abc"), Role.ADMIN).andExpect(status().isBadRequest());
        }
    }
}

package com.supportticket.api.auth;

import com.supportticket.api.auth.entity.RefreshToken;
import com.supportticket.api.auth.repository.RefreshTokenRepository;
import com.supportticket.api.auth.service.RefreshTokenService;
import com.supportticket.api.common.exception.InvalidTokenException;
import com.supportticket.api.security.JwtProperties;
import com.supportticket.api.security.JwtService;
import com.supportticket.api.security.TokenDenylistService;
import com.supportticket.api.user.entity.Role;
import com.supportticket.api.user.entity.User;
import com.supportticket.api.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class AuthTest {

    private static final String EMAIL = "ali@example.com";
    private static final String PASSWORD = "secret123";
    private static final String JWT_SECRET = Base64.getEncoder()
            .encodeToString("test-only-secret-that-is-long-enough!!".getBytes(StandardCharsets.UTF_8));
    private static final String OTHER_SECRET = Base64.getEncoder()
            .encodeToString("another-secret-that-the-api-never-uses".getBytes(StandardCharsets.UTF_8));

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
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtService jwtService;
    @Autowired TokenDenylistService denylist;
    @Autowired StringRedisTemplate redisTemplate;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired PlatformTransactionManager transactionManager;

    private User ali;

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
        redisTemplate.delete(redisTemplate.keys("denylist:*"));
        ali = userRepository.saveAndFlush(
                new User("Ali Ahmed", EMAIL, passwordEncoder.encode(PASSWORD), Role.CUSTOMER));
    }

    private record Tokens(String access, String refresh) {
    }

    private ResultActions send(String path, Object body) throws Exception {
        String content = body instanceof String raw ? raw : jsonMapper.writeValueAsString(body);
        return mockMvc.perform(post("/api/auth/" + path).contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions login(String email, String password) throws Exception {
        return send("login", Map.of("email", email, "password", password));
    }

    private ResultActions refresh(String token) throws Exception {
        return send("refresh", Map.of("refreshToken", token));
    }

    private ResultActions logout(String refreshToken, String authorization) throws Exception {
        var builder = post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("refreshToken", refreshToken)));
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return mockMvc.perform(builder);
    }

    private ResultActions me(String accessToken) throws Exception {
        return mockMvc.perform(get("/api/users/me").header("Authorization", "Bearer " + accessToken));
    }

    private Tokens tokens(ResultActions result) throws Exception {
        JsonNode node = jsonMapper.readTree(
                result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return new Tokens(node.get("token").asString(), node.get("refreshToken").asString());
    }

    private Tokens loggedIn() throws Exception {
        return tokens(login(EMAIL, PASSWORD));
    }

    private static Map<String, Object> registration(String email, String password) {
        Map<String, Object> request = new HashMap<>();
        request.put("fullName", "Sara Saleh");
        request.put("email", email);
        request.put("password", password);
        return request;
    }

    private RefreshToken stored(String raw) throws Exception {
        String hash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        return refreshTokenRepository.findByTokenHash(hash).orElseThrow();
    }

    private void disableAli() {
        ali.setEnabled(false);
        userRepository.saveAndFlush(ali);
    }

    private static String jwt(String subject, Instant expiration, String secret) {
        return Jwts.builder().id("test-id").subject(subject).claim("role", "ADMIN")
                .expiration(Date.from(expiration))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret)))
                .compact();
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
    class Register {

        @Test
        void returnsWorkingTokensAndNoUserSecrets() throws Exception {
            ResultActions result = send("register", registration("sara@example.com", PASSWORD))
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(900))
                    .andExpect(jsonPath("$.password").doesNotExist())
                    .andExpect(jsonPath("$.passwordHash").doesNotExist());
            Tokens tokens = tokens(result);

            me(tokens.access()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.email").value("sara@example.com"));
            refresh(tokens.refresh()).andExpect(status().isOk());
        }

        @Test
        void storesEnabledCustomerWithHashedPassword() throws Exception {
            send("register", registration("sara@example.com", PASSWORD)).andExpect(status().isOk());

            User saved = userRepository.findByEmailIgnoreCase("sara@example.com").orElseThrow();
            assertThat(saved.getFullName()).isEqualTo("Sara Saleh");
            assertThat(saved.getRole()).isEqualTo(Role.CUSTOMER);
            assertThat(saved.isEnabled()).isTrue();
            assertThat(saved.getPasswordHash()).isNotEqualTo(PASSWORD);
            assertThat(passwordEncoder.matches(PASSWORD, saved.getPasswordHash())).isTrue();
        }

        @Test
        void registeredUserCanLogIn() throws Exception {
            send("register", registration("sara@example.com", PASSWORD)).andExpect(status().isOk());

            login("sara@example.com", PASSWORD).andExpect(status().isOk());
        }

        @Test
        void emailIsStoredInLowerCase() throws Exception {
            send("register", registration("Sara@Example.COM", PASSWORD)).andExpect(status().isOk());

            assertThat(userRepository.findByEmailIgnoreCase("sara@example.com").orElseThrow().getEmail())
                    .isEqualTo("sara@example.com");
        }

        @ParameterizedTest
        @ValueSource(strings = {EMAIL, "ALI@Example.com"})
        void duplicateEmailIsRejectedIgnoringCase(String email) throws Exception {
            send("register", registration(email, PASSWORD)).andExpect(status().isConflict());

            assertThat(userRepository.count()).isEqualTo(1);
            assertThat(refreshTokenRepository.count()).isZero();
        }

        @Test
        void concurrentRegistrationsCreateOnlyOneUser() throws Exception {
            List<Integer> statuses = runTogether(4,
                    () -> send("register", registration("sara@example.com", PASSWORD)));

            assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409, 409);
            assertThat(userRepository.count()).isEqualTo(2);
        }

        @ParameterizedTest
        @CsvSource({"role, ADMIN", "enabled, true", "id, 1"})
        void protectedFieldsCannotBeSent(String field, String value) throws Exception {
            Map<String, Object> request = registration("sara@example.com", PASSWORD);
            request.put(field, value);

            send("register", request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Unknown field '" + field + "'"));

            assertThat(userRepository.count()).isEqualTo(1);
        }

        @Test
        void emptyBodyReportsEveryRequiredField() throws Exception {
            send("register", "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Validation error"))
                    .andExpect(jsonPath("$.errors.fullName").exists())
                    .andExpect(jsonPath("$.errors.email").exists())
                    .andExpect(jsonPath("$.errors.password").exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   ", "not-an-email", "@example.com"})
        void invalidEmailIsRejected(String email) throws Exception {
            send("register", registration(email, PASSWORD))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.email").exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   "})
        void blankNameIsRejected(String name) throws Exception {
            Map<String, Object> request = registration("sara@example.com", PASSWORD);
            request.put("fullName", name);

            send("register", request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.fullName").exists());
        }

        @ParameterizedTest
        @CsvSource({"100, 200", "101, 400"})
        void nameLengthIsLimitedTo100(int length, int expected) throws Exception {
            Map<String, Object> request = registration("sara@example.com", PASSWORD);
            request.put("fullName", "a".repeat(length));

            send("register", request).andExpect(status().is(expected));
        }

        @ParameterizedTest
        @CsvSource({"a, 7, 400", "a, 8, 200", "a, 72, 200", "a, 73, 400", "é, 36, 200", "é, 37, 400"})
        void passwordLimitsCountUtf8Bytes(String character, int count, int expected) throws Exception {
            String password = character.repeat(count);

            ResultActions result = send("register", registration("sara@example.com", password))
                    .andExpect(status().is(expected));

            if (expected == 400) {
                result.andExpect(jsonPath("$.errors.password").exists());
            } else {
                login("sara@example.com", password).andExpect(status().isOk());
            }
        }

        @Test
        void blankPasswordIsRejected() throws Exception {
            send("register", registration("sara@example.com", " ".repeat(10)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.password").exists());
        }
    }

    @Nested
    class Login {

        @Test
        void returnsWorkingTokens() throws Exception {
            Tokens tokens = tokens(login(EMAIL, PASSWORD)
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(900)));

            me(tokens.access()).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(ali.getId()));
            refresh(tokens.refresh()).andExpect(status().isOk());
        }

        @Test
        void emailIsCaseInsensitive() throws Exception {
            login("ALI@Example.com", PASSWORD).andExpect(status().isOk());
        }

        @ParameterizedTest
        @EnumSource(Role.class)
        void everyRoleCanLogIn(Role role) throws Exception {
            ali.setRole(role);
            userRepository.saveAndFlush(ali);

            me(loggedIn().access()).andExpect(status().isOk()).andExpect(jsonPath("$.role").value(role.name()));
        }

        @Test
        void accessTokenHasExpectedClaims() throws Exception {
            Claims claims = jwtService.parse(loggedIn().access());

            assertThat(claims.getSubject()).isEqualTo(ali.getId().toString());
            assertThat(claims.getId()).isNotBlank();
            assertThat(claims.get("role")).isNull();
            assertThat(Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()))
                    .isEqualTo(Duration.ofSeconds(900));
        }

        @Test
        void everyLoginIssuesDifferentTokens() throws Exception {
            Tokens first = loggedIn();
            Tokens second = loggedIn();

            assertThat(first.access()).isNotEqualTo(second.access());
            assertThat(first.refresh()).isNotEqualTo(second.refresh());
            assertThat(refreshTokenRepository.count()).isEqualTo(2);
        }

        @Test
        void refreshTokenIsStoredHashedForSevenDays() throws Exception {
            String raw = loggedIn().refresh();

            RefreshToken token = stored(raw);
            assertThat(token.getTokenHash()).hasSize(64).isNotEqualTo(raw);
            assertThat(token.isRevoked()).isFalse();
            assertThat(token.getUser().getId()).isEqualTo(ali.getId());
            assertThat(token.getExpiresAt())
                    .isCloseTo(Instant.now().plus(7, ChronoUnit.DAYS), within(1, ChronoUnit.MINUTES));
        }

        @Test
        void wrongPasswordAndUnknownEmailAreIndistinguishable() throws Exception {
            String wrongPassword = login(EMAIL, "wrong-password")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid email or password"))
                    .andReturn().getResponse().getContentAsString();
            String unknownEmail = login("nobody@example.com", "wrong-password")
                    .andExpect(status().isUnauthorized())
                    .andReturn().getResponse().getContentAsString();

            assertThat(unknownEmail).isEqualTo(wrongPassword);
            assertThat(refreshTokenRepository.count()).isZero();
        }

        @Test
        void passwordIsCaseSensitive() throws Exception {
            login(EMAIL, PASSWORD.toUpperCase()).andExpect(status().isUnauthorized());
        }

        @Test
        void disabledAccountCannotLogIn() throws Exception {
            disableAli();

            login(EMAIL, PASSWORD)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.detail").value("Account is disabled"));

            assertThat(refreshTokenRepository.count()).isZero();
        }

        @Test
        void disabledStatusIsNotRevealedWithoutTheRightPassword() throws Exception {
            disableAli();

            login(EMAIL, "wrong-password")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid email or password"));
        }

        @Test
        void emptyBodyReportsEveryRequiredField() throws Exception {
            send("login", "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.email").exists())
                    .andExpect(jsonPath("$.errors.password").exists());
        }

        @ParameterizedTest
        @CsvSource({"not-an-email, secret123, email", "'', secret123, email", "ali@example.com, '', password"})
        void invalidFieldIsRejected(String email, String password, String field) throws Exception {
            login(email, password)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + field).exists());
        }

        @Test
        void invalidAccessTokenDoesNotBlockLogin() throws Exception {
            mockMvc.perform(post("/api/auth/login").header("Authorization", "Bearer garbage")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(jsonMapper.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD))))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    class Refresh {

        @Test
        void rotatesTheRefreshToken() throws Exception {
            Tokens first = loggedIn();

            Tokens second = tokens(refresh(first.refresh())
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(900)));

            assertThat(second.refresh()).isNotEqualTo(first.refresh());
            assertThat(second.access()).isNotEqualTo(first.access());
            assertThat(stored(first.refresh()).isRevoked()).isTrue();
            assertThat(stored(second.refresh()).isRevoked()).isFalse();
            me(second.access()).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(ali.getId()));
        }

        @Test
        void rotatedTokensCanBeChained() throws Exception {
            Tokens tokens = loggedIn();
            for (int i = 0; i < 3; i++) {
                tokens = tokens(refresh(tokens.refresh()));
            }

            assertThat(stored(tokens.refresh()).isRevoked()).isFalse();
        }

        @Test
        void otherSessionsSurviveARefresh() throws Exception {
            Tokens phone = loggedIn();
            Tokens laptop = loggedIn();

            refresh(phone.refresh()).andExpect(status().isOk());

            refresh(laptop.refresh()).andExpect(status().isOk());
        }

        @Test
        void reuseRevokesEverySessionOfThatUser() throws Exception {
            Tokens stolen = loggedIn();
            Tokens otherSession = loggedIn();
            Tokens rotated = tokens(refresh(stolen.refresh()));

            refresh(stolen.refresh())
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid refresh token"));

            assertThat(refreshTokenRepository.findAll()).hasSize(3).allMatch(RefreshToken::isRevoked);
            refresh(rotated.refresh()).andExpect(status().isUnauthorized());
            refresh(otherSession.refresh()).andExpect(status().isUnauthorized());
        }

        @Test
        void reuseDoesNotAffectOtherUsers() throws Exception {
            Tokens sara = tokens(send("register", registration("sara@example.com", PASSWORD)));
            Tokens stolen = loggedIn();
            refresh(stolen.refresh()).andExpect(status().isOk());

            refresh(stolen.refresh()).andExpect(status().isUnauthorized());

            refresh(sara.refresh()).andExpect(status().isOk());
        }

        @Test
        void concurrentUseSucceedsOnlyOnce() throws Exception {
            String token = loggedIn().refresh();

            List<Integer> statuses = runTogether(4, () -> refresh(token));

            assertThat(statuses).containsExactlyInAnyOrder(200, 401, 401, 401);
        }

        @Test
        void expiredTokenIsRejected() throws Exception {
            String token = loggedIn().refresh();
            jdbcTemplate.update("update refresh_tokens set expires_at = ?",
                    Timestamp.from(Instant.now().minusSeconds(1)));

            refresh(token)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Refresh token expired"));
        }

        @Test
        void unknownTokenIsRejected() throws Exception {
            refresh("unknown-token")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid refresh token"));
        }

        @Test
        void accessTokenIsNotARefreshToken() throws Exception {
            refresh(loggedIn().access()).andExpect(status().isUnauthorized());
        }

        @Test
        void disabledAccountCannotRefresh() throws Exception {
            String token = loggedIn().refresh();
            disableAli();

            refresh(token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.detail").value("Account is disabled"));
        }

        @Test
        void deletedUserCannotRefresh() throws Exception {
            String token = loggedIn().refresh();
            userRepository.deleteById(ali.getId());

            refresh(token).andExpect(status().isUnauthorized());
        }

        @Test
        void refreshedTokenUsesTheCurrentRole() throws Exception {
            String token = loggedIn().refresh();
            ali.setRole(Role.AGENT);
            userRepository.saveAndFlush(ali);

            Tokens tokens = tokens(refresh(token));

            me(tokens.access()).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("AGENT"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"refreshToken\": null}", "{\"refreshToken\": \"  \"}"})
        void missingTokenIsRejected(String body) throws Exception {
            send("refresh", body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.refreshToken").exists());
        }
    }

    @Nested
    class RevokeIfActive {

        private final RefreshTokenRepository mockRepository = Mockito.mock(RefreshTokenRepository.class);
        private final RefreshTokenService mockedService = new RefreshTokenService(
                mockRepository, Mockito.mock(UserRepository.class), new JwtProperties(JWT_SECRET, 900, 7));

        private int revokeIfActive(Long id) {
            Integer updated = new TransactionTemplate(transactionManager)
                    .execute(status -> refreshTokenRepository.revokeIfActive(id));
            return updated;
        }

        private void storedActiveToken(int revokeIfActiveResult) {
            User user = Mockito.mock(User.class);
            Mockito.when(user.getId()).thenReturn(42L);
            Mockito.when(user.isEnabled()).thenReturn(true);
            RefreshToken token = Mockito.mock(RefreshToken.class);
            Mockito.when(token.getId()).thenReturn(7L);
            Mockito.when(token.getUser()).thenReturn(user);
            Mockito.when(mockRepository.findByTokenHash(anyString())).thenReturn(Optional.of(token));
            Mockito.when(mockRepository.revokeIfActive(7L)).thenReturn(revokeIfActiveResult);
        }

        @Test
        void revokesAnActiveTokenExactlyOnce() throws Exception {
            String raw = loggedIn().refresh();
            Long id = stored(raw).getId();

            assertThat(revokeIfActive(id)).isEqualTo(1);
            assertThat(revokeIfActive(id)).isZero();
            assertThat(stored(raw).isRevoked()).isTrue();
        }

        @Test
        void leavesOtherTokensActive() throws Exception {
            String first = loggedIn().refresh();
            String second = loggedIn().refresh();

            revokeIfActive(stored(first).getId());

            assertThat(stored(second).isRevoked()).isFalse();
        }

        @Test
        void returnsZeroForUnknownToken() {
            assertThat(revokeIfActive(Long.MAX_VALUE)).isZero();
        }

        @Test
        void consumeUsesTheConditionalUpdateAndReturnsTheUser() {
            storedActiveToken(1);

            User user = mockedService.consume("raw-token");

            assertThat(user.getId()).isEqualTo(42L);
            Mockito.verify(mockRepository).revokeIfActive(7L);
            Mockito.verify(mockRepository, Mockito.never()).revokeAllByUserId(anyLong());
        }

        @Test
        void consumeThatLosesTheRaceRevokesEverySessionAndRejects() {
            storedActiveToken(0);

            assertThatThrownBy(() -> mockedService.consume("raw-token"))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessage("Invalid refresh token");

            Mockito.verify(mockRepository).revokeAllByUserId(42L);
        }

        @Test
        void tokenRevokedBetweenReadAndUpdateIsRejectedOverHttp() throws Exception {
            Tokens tokens = loggedIn();
            Tokens otherSession = loggedIn();
            revokeIfActive(stored(tokens.refresh()).getId());

            refresh(tokens.refresh())
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid refresh token"));

            refresh(otherSession.refresh()).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    class Logout {

        @Test
        void revokesBothTokens() throws Exception {
            Tokens tokens = loggedIn();

            logout(tokens.refresh(), "Bearer " + tokens.access()).andExpect(status().isNoContent());

            me(tokens.access())
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Access token revoked"));
            assertThat(stored(tokens.refresh()).isRevoked()).isTrue();
            refresh(tokens.refresh()).andExpect(status().isUnauthorized());
        }

        @Test
        void denylistEntryExpiresWithTheAccessToken() throws Exception {
            Tokens tokens = loggedIn();

            logout(tokens.refresh(), "Bearer " + tokens.access()).andExpect(status().isNoContent());

            Long ttl = redisTemplate.getExpire("denylist:" + jwtService.parse(tokens.access()).getId());
            assertThat(ttl).isBetween(800L, 900L);
        }

        @Test
        void otherSessionsStayLoggedIn() throws Exception {
            Tokens phone = loggedIn();
            Tokens laptop = loggedIn();

            logout(phone.refresh(), "Bearer " + phone.access()).andExpect(status().isNoContent());

            me(laptop.access()).andExpect(status().isOk());
            refresh(laptop.refresh()).andExpect(status().isOk());
        }

        @Test
        void withoutAccessTokenRevokesOnlyTheRefreshToken() throws Exception {
            Tokens tokens = loggedIn();

            logout(tokens.refresh(), null).andExpect(status().isNoContent());

            me(tokens.access()).andExpect(status().isOk());
            assertThat(stored(tokens.refresh()).isRevoked()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"Bearer garbage", "Bearer ", "Basic YTpi"})
        void invalidAuthorizationStillRevokesTheRefreshToken(String authorization) throws Exception {
            Tokens tokens = loggedIn();

            logout(tokens.refresh(), authorization).andExpect(status().isNoContent());

            assertThat(stored(tokens.refresh()).isRevoked()).isTrue();
            assertThat(redisTemplate.keys("denylist:*")).isEmpty();
        }

        @Test
        void expiredAccessTokenIsAcceptedButNotDenylisted() throws Exception {
            Tokens tokens = loggedIn();
            String expired = jwt(ali.getId().toString(), Instant.now().minusSeconds(60), JWT_SECRET);

            logout(tokens.refresh(), "Bearer " + expired).andExpect(status().isNoContent());

            assertThat(redisTemplate.keys("denylist:*")).isEmpty();
        }

        @Test
        void isIdempotent() throws Exception {
            Tokens tokens = loggedIn();

            logout(tokens.refresh(), "Bearer " + tokens.access()).andExpect(status().isNoContent());
            logout(tokens.refresh(), "Bearer " + tokens.access()).andExpect(status().isNoContent());
        }

        @Test
        void unknownRefreshTokenReturns204() throws Exception {
            logout("unknown-token", null).andExpect(status().isNoContent());
        }

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"refreshToken\": \"\"}"})
        void missingTokenIsRejected(String body) throws Exception {
            send("logout", body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.refreshToken").exists());
        }

        @Test
        void userCanLogInAgain() throws Exception {
            Tokens tokens = loggedIn();
            logout(tokens.refresh(), "Bearer " + tokens.access()).andExpect(status().isNoContent());

            me(loggedIn().access()).andExpect(status().isOk());
        }
    }

    @Nested
    class AccessTokens {

        private void rejected(String token, String detail) throws Exception {
            me(token)
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"))
                    .andExpect(header().string("Content-Type", "application/problem+json;charset=UTF-8"))
                    .andExpect(jsonPath("$.title").value("Unauthorized"))
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.detail").value(detail));
        }

        @Test
        void missingTokenIsRejected() throws Exception {
            mockMvc.perform(get("/api/users/me"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"));
        }

        @Test
        void otherAuthenticationSchemesAreRejected() throws Exception {
            mockMvc.perform(get("/api/users/me").header("Authorization", "Basic YTpi"))
                    .andExpect(status().isUnauthorized());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "garbage", "a.b.c"})
        void malformedTokenIsRejected(String token) throws Exception {
            rejected(token, "Invalid access token");
        }

        @Test
        void validSignedTokenIsAccepted() throws Exception {
            me(jwt(ali.getId().toString(), Instant.now().plusSeconds(60), JWT_SECRET)).andExpect(status().isOk());
        }

        @Test
        void expiredTokenIsRejected() throws Exception {
            rejected(jwt(ali.getId().toString(), Instant.now().minusSeconds(60), JWT_SECRET), "Access token expired");
        }

        @Test
        void tokenSignedWithAnotherKeyIsRejected() throws Exception {
            rejected(jwt(ali.getId().toString(), Instant.now().plusSeconds(60), OTHER_SECRET), "Invalid access token");
        }

        @Test
        void unsignedTokenIsRejected() throws Exception {
            String token = Jwts.builder().id("test-id").subject(ali.getId().toString())
                    .expiration(Date.from(Instant.now().plusSeconds(60))).compact();

            rejected(token, "Invalid access token");
        }

        @Test
        void tamperedSubjectIsRejected() throws Exception {
            User admin = userRepository.saveAndFlush(new User("Admin", "admin@example.com", "hash", Role.ADMIN));
            String[] parts = loggedIn().access().split("\\.");
            String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            String tampered = payload.replace(
                    "\"sub\":\"" + ali.getId() + "\"", "\"sub\":\"" + admin.getId() + "\"");
            assertThat(tampered).isNotEqualTo(payload);
            parts[1] = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(tampered.getBytes(StandardCharsets.UTF_8));

            rejected(String.join(".", parts), "Invalid access token");
        }

        @ParameterizedTest
        @ValueSource(strings = {"not-a-number", "9223372036854775807"})
        void tokenForUnknownSubjectIsRejected(String subject) throws Exception {
            rejected(jwt(subject, Instant.now().plusSeconds(60), JWT_SECRET), "Invalid access token");
        }

        @Test
        void refreshTokenIsNotAnAccessToken() throws Exception {
            rejected(loggedIn().refresh(), "Invalid access token");
        }

        @Test
        void disablingAnAccountBlocksItsExistingToken() throws Exception {
            String token = loggedIn().access();
            disableAli();

            rejected(token, "Account is disabled");
        }

        @Test
        void roleClaimInTheTokenDoesNotGrantPermissions() throws Exception {
            String token = jwt(ali.getId().toString(), Instant.now().plusSeconds(60), JWT_SECRET);

            mockMvc.perform(get("/api/users").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class Denylist {

        @Test
        void deniesOnlyTheGivenToken() {
            denylist.deny("one", Date.from(Instant.now().plusSeconds(60)));

            assertThat(denylist.isDenied("one")).isTrue();
            assertThat(denylist.isDenied("two")).isFalse();
        }

        @Test
        void ignoresTokensThatAlreadyExpired() {
            denylist.deny("old", Date.from(Instant.now().minusSeconds(1)));

            assertThat(denylist.isDenied("old")).isFalse();
        }

        @Test
        void redisOutageDoesNotBreakRequests() {
            StringRedisTemplate broken = Mockito.mock(StringRedisTemplate.class);
            Mockito.when(broken.hasKey(anyString())).thenThrow(new RedisConnectionFailureException("down"));
            Mockito.when(broken.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
            TokenDenylistService service = new TokenDenylistService(broken);

            assertThat(service.isDenied("any")).isFalse();
            assertThatCode(() -> service.deny("any", Date.from(Instant.now().plusSeconds(60))))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    class RequestBodies {

        @ParameterizedTest
        @ValueSource(strings = {"register", "login", "refresh", "logout"})
        void malformedBodyIsRejected(String path) throws Exception {
            send(path, "{")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Malformed request"))
                    .andExpect(jsonPath("$.detail").value("Request body is missing or malformed"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"register", "login", "refresh", "logout"})
        void missingBodyIsRejected(String path) throws Exception {
            send(path, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.title").value("Malformed request"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"register", "login", "refresh", "logout"})
        void unknownFieldIsRejected(String path) throws Exception {
            send(path, "{\"unexpected\": 1}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Unknown field 'unexpected'"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"register", "login", "refresh", "logout"})
        void bodyMustBeJson(String path) throws Exception {
            mockMvc.perform(post("/api/auth/" + path).contentType(MediaType.TEXT_PLAIN).content("hello"))
                    .andExpect(status().isUnsupportedMediaType());
        }
    }
}

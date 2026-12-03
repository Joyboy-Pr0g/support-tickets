# 1-Dependency Injection (DI) Problems:

## 1. Circular dependencies
**Problem:** *"Class A requires an instance of class B through constructor injection, and class B requires an instance of class A through constructor injection. If you configure beans for classes A and B to be injected into each other, the Spring IoC container detects this circular reference at runtime, and throws a BeanCurrentlyInCreationException.?"*

> **Solution: by editing the source code and instead of using constructor arguments to use setter methods**

## 2. Missing or Invalid Property
**Problem:** *"Bean throws an exception as a result of a missing or invalid property. This potentially delayed visibility of some configuration issues"*

> **Solution: ApplicationContext by defualt implement a singleton beans as a pre-instatiate at the cost of upfront time and memory to create these beans before they are actually needed!**

> **We can still change this behavior later by letting ApplicationContext be initialized lazily instead of pre-instatiated!**

## 3. Dirty checking.

* `Ticket ticket = entityManager.find(Ticket.class, 1L); ticket.setTitle("Updated ticket");`
**Problem:** *"Why can Hibernate update the database without you explicitly calling save() again?"*

> **Hibernate can update the database automatically because of a built-in mechanism called Automatic Dirty Checking.When an entity is in the Managed state inside the Persistence Context, Hibernate does not just hold a single copy of your object in memory—it actually keeps two:Your live Java object: The instance your code interacts with and modifies using setters (e.g., user.setName("Ali")).A hidden snapshot: An exact copy of the entity's original field values captured at the exact moment it was loaded from the database (via find()) or saved (persist()).!**

# 2-Testing Problems:

## 1. Every old test failed with 401
**Problem:** *"The 10 tests in `UserTest` were written before Spring Security was added. Every request was anonymous, so every test got 401 instead of the status it was checking."*

> **Solution: create a real access token in the test with `JwtService.generateAccessToken(UserPrincipal.from(user))` and send it as `Authorization: Bearer ...`. The tests now run through the real filter chain, so they also check security.**

## 2. Tests were using my real database and Redis
**Problem:** *"`application.yaml` imports `.env`, so a plain `@SpringBootTest` connects to my real PostgreSQL and Redis, uses my real JWT secret, and creates my real admin. Tests could delete my data."*

> **Solution: Testcontainers. Each test class starts its own `postgres:16-alpine` and `redis:7-alpine` containers, and `@DynamicPropertySource` points Spring at them. It also sets a dummy JWT secret and an empty `app.admin.email`, so nothing from `.env` is used. `deleteAllInBatch()` in `@BeforeEach` gives every test a clean database.**

> **Note:** `SupportTicketApiApplicationTests` still uses `.env`, so run `.\mvnw.cmd test "-Dtest=UserTest,AuthTest"` until it is moved to containers too.

## 3. A test passed for the wrong reason
**Problem:** *"`lastAdminCannotRemoveTheirOwnAdminRole` only checked that the admin was still ADMIN afterwards. When I changed the URL to `/api/users/{id}/role`, the test kept calling the old URL, got 404, nothing changed, and the test still passed."*

> **Solution: always assert the response status as well as the end state: `.andExpect(status().isBadRequest())`. A test that checks only "nothing changed" passes for every kind of failure, including 404.**

## 4. The `Long` comparison bug can't be seen with small ids
**Problem:** *"`if (id == me.getId())` compares two `Long` objects by **reference**. Java caches `Long` values from -128 to 127, so for small ids both sides are the same cached object and `==` happens to work. In a fresh test database the ids are small, so a normal test never sees the bug. An admin with id 200 could reach the delete code for their own account."*

> **Solution: compare with `Objects.equals(id, me.getId())`. The test `cannotDeleteOwnAccountWhenIdIsOutsideLongCache` moves the user to id 1,000,000 with `JdbcTemplate`, so the bug shows every time, whatever order the tests run in.**

> **Note:** with `==`, the request still returned 400, because a later rule ("Can not delete another admin") caught it. Only the **message** was wrong, so the test must check `$.detail`, not just the status.

## 5. Race conditions only appear under parallel requests
**Problem:** *"Two refresh requests with the same token, or two registrations with the same email, at the same moment. Running requests one after another never shows the problem."*

> **Solution: start several threads together with a `CountDownLatch` (`runTogether(4, ...)`) and check that exactly one request succeeds. For a result that doesn't depend on timing, also test the losing path directly: a mock repository that makes `revokeIfActive` return `0`, which is exactly what the losing request sees.**

## 6. Removing the `role` claim broke tests
**Problem:** *"After removing the unused `role` claim from the JWT, 6 tests failed. They read `role` from the token, and `tamperedPayloadIsRejected` worked by replacing `CUSTOMER` in the payload, a word that was no longer there."*

> **Solution: check the role through `/api/users/me` (from the database) instead of the token, assert the token has **no** `role` claim, and tamper with `sub` instead. Changing `sub` to another user's id is the more realistic attack anyway.**

## 7. Checking that a secret is never logged
**Problem:** *"How do I test that the admin password never appears in the logs?"*

> **Solution: `@ExtendWith(OutputCaptureExtension.class)` and a `CapturedOutput` parameter. Run `AdminInitializer`, then `assertThat(output.getAll()).doesNotContain(PASSWORD)`.**

## 8. Making sure the tests can actually fail
**Problem:** *"A green test only proves something if it would go red when the code is wrong."*

> **Solution: break the code on purpose in a copy of the project (remove `@PreAuthorize`, use `==`, ignore the `revokeIfActive` result) and check that at least one test fails. Every one of those changes was caught.**


# 3-Bugs Found and Fixed:

## 1. Any user could make themselves SUB_ADMIN (critical)
**Problem:** *"`PUT /api/users/` had no `@PreAuthorize` and changed the **caller's own** role. A customer could send `{"role":"SUB_ADMIN"}` and get admin powers. The only ADMIN could also demote themselves."*

> **Solution: `PUT /api/users/{id}/role` with `@PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")`, plus service rules: nobody changes their own role, nobody changes an ADMIN, and a SUB_ADMIN can't manage the SUB_ADMIN role.**

## 2. `hasRole` with two roles
**Problem:** *"`hasRole('ADMIN','SUB_ADMIN')` is not valid. `hasRole` takes one role, so evaluating the expression throws and every caller gets 500, admins included."*

> **Solution: `hasAnyRole('ADMIN','SUB_ADMIN')`.**

## 3. `SUB_AADMIN` typo
**Problem:** *"The enum was `SUB_AADMIN`. The DB `CHECK` constraint only allowed `'SUB_ADMIN'`, so creating a sub-admin returned 409, and `hasAnyRole('ADMIN','SUB_ADMIN')` never matched `ROLE_SUB_AADMIN`, so sub-admins got 403 everywhere. The feature never worked."*

> **Solution: fix the enum name. Keep the Java enum and the SQL `CHECK` in sync, and test every role (`@EnumSource(Role.class)`).**

## 4. Admin password written to the log
**Problem:** *"`log.info("Initial admin account created {}", props)` printed the whole `AdminProperties` record. A record's `toString()` includes **every** field, password included."*

> **Solution: log only the email. Never log a whole record or entity that has a secret in it.**

## 5. Database error details sent to the client
**Problem:** *"The `DataIntegrityViolationException` handler sent `ex.getMessage()` to the client, which shows SQL, table names and constraint names. A catch-all `IllegalArgumentException` handler did the same for any library's internal message."*

> **Solution: log the details on the server and return a fixed message ("The request conflicts with existing data"). Only my own exceptions expose `getMessage()`. The catch-all handler was removed.**

## 6. Logout broke when Redis was down
**Problem:** *"`deny()` wasn't guarded and ran inside the `@Transactional` logout. A Redis error rolled back the refresh-token revocation and returned 500, so the refresh token stayed valid."*

> **Solution: `logout` is no longer `@Transactional`. The refresh token is revoked and committed first, and `TokenDenylistService` catches `DataAccessException` and logs a warning.**

## 7. Admin-created users could never log in
**Problem:** *"The generated password was hashed and then thrown away, so nobody knew it. Nothing created the first ADMIN either, so on a fresh database the admin side couldn't be reached."*

> **Solution: return the generated password once in `CreatedUser`, and add `AdminInitializer`, which creates the first ADMIN from `app.admin.*` at startup if none exists.**

## 8. Two parallel refreshes both succeeded
**Problem:** *"Both requests read `revoked = false` before either one wrote, so the same refresh token was used twice and reuse detection never fired."*

> **Solution: `revokeIfActive`, a conditional `UPDATE ... WHERE revoked = false` that returns the row count. `0` means another request won, so revoke all the user's sessions and reject. See `06-transactions.md`, section 7.**

## 9. Jackson 2 vs Jackson 3 exception types
**Problem:** *"Spring Boot 4 uses Jackson 3 (`tools.jackson.*`), but the handler checked `com.fasterxml...` exception types. Those `instanceof` checks never matched, so `{"foo": 1}` got "Request body is missing or malformed" instead of "Unknown field 'foo'"."*

> **Solution: import `tools.jackson.databind.exc.UnrecognizedPropertyException` and `InvalidFormatException`. The `unknownFieldIsRejected` tests protect it.**

## 10. Unused `role` claim in the JWT
**Problem:** *"The token carried a `role` claim, but `@PreAuthorize` reads the role that the filter loads from the database. The claim was never used, and it suggested the token could be trusted for the role."*

> **Solution: remove the claim. The database is the only source of the role, so a role change or a disabled account takes effect immediately.**

## 11. Disabled accounts were revealed without the password
**Problem:** *"Spring checks "account disabled" before the password. Logging in to a disabled account with a **wrong** password returned 403 "Account is disabled", which confirmed the account exists."*

> **Solution: run the status check after the password check: `setPreAuthenticationChecks(user -> {})` and `setPostAuthenticationChecks(new AccountStatusUserDetailsChecker())`.**

## 12. `%` and `_` in search matched every user
**Problem:** *"The search text went straight into a `LIKE` pattern. In `LIKE`, `%` means "anything" and `_` means "any one character", so searching for `%` returned everyone."*

> **Solution: escape them and tell `like` the escape character. Escape `!` first, otherwise you escape your own escapes:**
> ```java
> value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
> cb.like(cb.lower(root.get("email")), pattern, '!')
> ```
> **While fixing it I dropped the final `+ "%"`, so search only matched the end of a name. The tests caught it.**

## 13. `PUT /me` returned the old `updatedAt`
**Problem:** *"`@LastModifiedDate` is set when Hibernate flushes, which is at commit, after the response was already built."*

> **Solution: call `userRepo.flush()` before mapping to the response. See `06-transactions.md`, section 5.**

# Spring Security

How authentication and authorization work in this API, from the request arriving to the 401/403 response.

## 1. Two questions

| Question | Name | Failure | Handled by |
| :--- | :--- | :--- | :--- |
| **Who are you?** | Authentication | **401 Unauthorized** | `RestAuthenticationEntryPoint` |
| **Are you allowed to do this?** | Authorization | **403 Forbidden** | `RestAccessDeniedHandler` |

> **Rule of thumb:** no token or a bad token is **401**. A valid token whose role isn't allowed is **403**.

## 2. The filter chain (`SecurityConfig`)

Every request passes through a chain of servlet filters **before** it reaches a controller. I configure that chain with one `SecurityFilterChain` bean:

```java
http.csrf(AbstractHttpConfigurer::disable)
    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
    .exceptionHandling(e -> e
        .authenticationEntryPoint(entryPoint)
        .accessDeniedHandler(accessDeniedHandler))
    .authorizeHttpRequests(auth -> auth
        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login",
                         "/api/auth/refresh", "/api/auth/logout").permitAll()
        .requestMatchers("/actuator/health").permitAll()
        .requestMatchers("/error").permitAll()
        .anyRequest().authenticated())
    .addFilterBefore(new JwtAuthenticationFilter(jwtService, cds, tdl),
                     UsernamePasswordAuthenticationFilter.class);
```

| Setting | Why |
| :--- | :--- |
| `STATELESS` | No HTTP session. Every request must bring its own token. |
| CSRF disabled | CSRF attacks need the browser to send a cookie automatically. I use an `Authorization` header, not cookies. |
| `permitAll()` on auth endpoints | You can't need a token to get a token. |
| `anyRequest().authenticated()` | **Deny by default:** a new endpoint is protected even if I forget to configure it. |
| `new JwtAuthenticationFilter(...)` instead of `@Component` | If the filter were a bean, Spring Boot would **also** register it as a normal servlet filter, so it would run twice. |

## 3. My JWT filter (`JwtAuthenticationFilter`)

It extends `OncePerRequestFilter` and does this on every request:

1. No `Authorization: Bearer ...` header? Do nothing and continue (the request stays **anonymous**).
2. Parse and verify the JWT signature and expiry (`jwtService.parse`).
3. Is the token's `jti` on the Redis **denylist** (logged out)? Mark it and continue as anonymous.
4. Load the user **from the database** by the `sub` claim (`cds.loadById`).
5. User enabled? Put an `Authentication` into the `SecurityContextHolder`. Now the request is "logged in".

> **Important design:** the filter **never rejects** a request itself. On a problem it only saves a reason (`request.setAttribute(AUTH_ERROR, "Access token expired")`) and continues. Later, `authorizeHttpRequests` decides. If the endpoint needs a login, the entry point sends 401 with that saved reason as `detail`.
>
> That is why `/api/auth/login` still works even when the client sends a broken old token (test: `invalidAccessTokenDoesNotBlockLogin`).

## 4. Roles and authorities

* `UserPrincipal` implements `UserDetails`, Spring's view of a user.
* `getAuthorities()` returns `ROLE_` + the role, for example `ROLE_SUB_ADMIN`.
* `hasRole('ADMIN')` adds the `ROLE_` prefix and checks for `ROLE_ADMIN`.

| Expression | Meaning |
| :--- | :--- |
| `hasRole('ADMIN')` | **Exactly one** role |
| `hasAnyRole('ADMIN','SUB_ADMIN')` | Any of several roles |
| `isAuthenticated()` | Any logged-in user |

> **Bug I hit:** `@PreAuthorize("hasRole('ADMIN','SUB_ADMIN')")`. `hasRole` takes one argument, so the expression fails at runtime with `Failed to evaluate expression` and every caller gets **500**, admins included. The fix is `hasAnyRole`.

> **Bug I hit earlier:** the enum said `SUB_AADMIN`. The authority became `ROLE_SUB_AADMIN`, so `hasAnyRole('ADMIN','SUB_ADMIN')` never matched. The DB `CHECK` constraint only allowed `'SUB_ADMIN'` as well, so creating one failed with 409. One typo broke the whole feature, and one test would have caught it.

## 5. Method security (`@PreAuthorize`)

`@EnableMethodSecurity` turns on annotations on controller and service methods:

```java
@PutMapping("/{id}/role")
@PreAuthorize("hasAnyRole('ADMIN','SUB_ADMIN')")
public UserResponse changeUserRole(...)
```

* `@PreAuthorize` runs **before** the method. On failure it throws `AccessDeniedException`, which becomes **403**.
* It only answers "may this **role** call this endpoint?". Rules about **which target** belong in the service:
  * Nobody changes their own role or deletes their own account.
  * Nobody changes the role of, or deletes, an `ADMIN`.
  * A `SUB_ADMIN` can't create, promote or delete another `SUB_ADMIN`.
  * These throw `BusinessRuleException`, which becomes **400**.

> **Bug I hit:** `PUT /api/users/` had **no** `@PreAuthorize`, and it changed the **caller's own** role. Any customer could make themselves `SUB_ADMIN`. **Fix:** add `hasAnyRole`, take the target `{id}` from the path, and add the service rules above.

> **Trap:** `AccessDeniedException` must reach Spring Security's `ExceptionTranslationFilter`. If I ever add `@ExceptionHandler(Exception.class)` to `GlobalExceptionHandler`, it would catch the exception first and turn every 403 into a 500.

## 6. Login: `AuthenticationManager` and `DaoAuthenticationProvider`

```
AuthService.login
  -> AuthenticationManager (ProviderManager)
     -> DaoAuthenticationProvider
        1. CustomUserDetailsService.loadUserByUsername(email)   (from DB)
        2. pre-checks       (I turned these off)
        3. BCrypt: does the password match the stored hash?
        4. post-checks      AccountStatusUserDetailsChecker: enabled? locked? expired?
```

| Failure | Exception | Response |
| :--- | :--- | :--- |
| Unknown email **or** wrong password | `BadCredentialsException` | 401 "Invalid email or password" (same message, so attackers can't tell which) |
| Right password, disabled account | `DisabledException` | 403 "Account is disabled" |

> **Bug I hit:** by default Spring checks "disabled" **before** the password. A disabled account with a **wrong** password answered 403 "Account is disabled", which told an attacker the account exists. **Fix:** move the status check after the password check:
> ```java
> provider.setPreAuthenticationChecks(user -> {});
> provider.setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
> ```
> Never remove the post-check line, or disabled users could log in.

> **Import trap:** `DisabledException` and `AuthenticationException` must come from `org.springframework.security...`. Other libraries have classes with the same names.

## 7. Passwords

* Stored as a **BCrypt** hash (`BCryptPasswordEncoder`), never in plain text. BCrypt is slow and salted on purpose, which makes guessing expensive.
* BCrypt only uses the first **72 bytes**. `"é"` is 2 bytes in UTF-8, so 37 of them is 74 bytes. My `@MaxUtf8Bytes(72)` validator counts **bytes**, not characters.
* Users created by an admin get a random password (`PasswordGenerator`), returned **once** in `CreatedUser`.
* The first `ADMIN` is created at startup by `AdminInitializer` from `app.admin.*`. It logs the **email only**: logging the `AdminProperties` record once printed the password.

## 8. Access token (JWT)

| Claim | Value |
| :--- | :--- |
| `jti` | Random UUID, used to deny this one token on logout |
| `sub` | User id |
| `iat` / `exp` | Issued at / expires (15 minutes) |

* Signed with **HMAC-SHA** using `app.jwt.secret`. Change one character of the payload and the signature check fails (test: `tamperedSubjectIsRejected`).
* **No `role` claim.** The filter loads the user from the database on every request, so the role in a token was never used. Reading from the DB costs one query per request, but a role change or a disabled account takes effect **immediately**, even for tokens already issued.

## 9. Refresh token

| Property | How |
| :--- | :--- |
| Value | 32 random bytes from `SecureRandom`, Base64-URL encoded |
| Stored as | **SHA-256 hash**. A fast hash is fine because the token is long and random; BCrypt is for short, human-chosen passwords. |
| Lifetime | 7 days |
| Rotation | Every `/refresh` revokes the old token and issues a new one |
| Reuse detection | Using a revoked token revokes **all** of that user's tokens |

The race between two parallel refreshes is solved with `revokeIfActive` (see `06-transactions.md`, section 7).

## 10. Logout

1. Revoke the refresh token in the DB.
2. Put the access token's `jti` into Redis as `denylist:<jti>`, with a TTL equal to the token's remaining lifetime. Redis deletes it automatically when the token would have expired anyway.
3. If Redis is down: log a warning and still return 204. This is a **trade-off**: the access token stays usable for at most 15 minutes, but logout never breaks.

## 11. Error responses

* Errors thrown **in the filter chain** (401/403) never reach `GlobalExceptionHandler`. `ErrorResponseWriter` writes the `application/problem+json` body by hand.
* Errors from controllers and services go through `GlobalExceptionHandler` as a `ProblemDetail`.
* Only **my own** exceptions show `getMessage()` to the client. For `DataIntegrityViolationException` I log the details and send a fixed message, because the real message contains SQL, table and constraint names.

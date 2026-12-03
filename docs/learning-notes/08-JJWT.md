# JJWT: How I Use JWTs in This Project

JJWT (`io.jsonwebtoken`, version **0.12.6**) is the library I use to **create** and **verify** access tokens. This note follows a token from configuration, to creation, to checking it on every request, to logout.

Related notes: `07-spring-security.md` (the filter chain) and `06-transactions.md` (refresh-token race).

## 1. What a JWT is

A JWT is three Base64-URL parts joined by dots:

```
eyJhbGciOiJIUzI1NiJ9.eyJqdGkiOiI3YjQ...In0.3kW9xQ...
└──── header ──────┘ └──── payload ────┘ └─ signature ─┘
```

| Part | Contains |
| :--- | :--- |
| **Header** | The algorithm, for example `{"alg":"HS256"}` |
| **Payload** | The **claims**: facts about the token (who, when, expiry) |
| **Signature** | HMAC of `header.payload` made with my secret key |

> **Important:** the payload is only **encoded, not encrypted**. Anyone can Base64-decode it and read it. The signature doesn't hide anything; it only proves **nobody changed it**. So I never put secrets in a token.

## 2. Dependencies (`pom.xml`)

| Artifact | Scope | Why |
| :--- | :--- | :--- |
| `jjwt-api` | compile | The interfaces I code against: `Jwts`, `Claims`, `Keys`, the exceptions |
| `jjwt-impl` | **runtime** | The real implementation. I never import it, so my code can't depend on internals. |
| `jjwt-gson` | **runtime** | Turns claims into JSON and back, using **Gson** |

> **Why Gson and not `jjwt-jackson`:** Spring Boot 4 uses **Jackson 3** (`tools.jackson.*`), while `jjwt-jackson` would pull in **Jackson 2** (`com.fasterxml.jackson.databind`). Two Jackson versions on the classpath is asking for confusion, so Gson keeps JJWT's JSON separate from Spring's.

JJWT finds `jjwt-impl` and `jjwt-gson` on its own at runtime (Java's `ServiceLoader`), so there is no configuration for them.

## 3. Configuration (`JwtProperties`)

```yaml
app:
  jwt:
    secret: ${JWT_SECRET}
    access-token-seconds: 900
    refresh-token-days: 7
```

```java
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(String secret, long accessTokenSeconds, long refreshTokenDays) {
}
```

* Registered with `@EnableConfigurationProperties({JwtProperties.class, ...})` in `SecurityConfig`.
* `secret` comes from `JWT_SECRET` in `.env`, which is in `.gitignore`. The real secret is **never in git**.
* Spring maps `access-token-seconds` to `accessTokenSeconds` automatically (relaxed binding).
* Tests use their own dummy secret through `@DynamicPropertySource`, never the real one.

## 4. The signing key (`JwtService` constructor)

```java
public JwtService(JwtProperties props) {
    this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(props.secret()));
    this.props = props;
}
```

1. `Decoders.BASE64.decode(...)`: the secret is stored as **Base64 text** and decoded back to raw bytes.
2. `Keys.hmacShaKeyFor(bytes)`: turns the bytes into a `SecretKey` for HMAC-SHA.
3. The key is built **once**, when the bean is created, and reused for every token.

| Key size | Algorithm JJWT chooses |
| :--- | :--- |
| Less than 32 bytes (256 bits) | **Refused** with `WeakKeyException`. The app won't start. |
| 32 to 47 bytes | **HS256** (my secret is 32 bytes) |
| 48 to 63 bytes | HS384 |
| 64 bytes or more | HS512 |

> **HMAC = symmetric:** the **same** key signs and verifies. Anyone with the secret can create valid tokens for **any** user, so the secret must be treated like a password: long, random, and never logged or committed.
>
> To generate one: `openssl rand -base64 32`.

## 5. Creating an access token (`generateAccessToken`)

```java
public String generateAccessToken(UserPrincipal user) {
    Instant now = Instant.now();

    return Jwts.builder()
            .id(UUID.randomUUID().toString())
            .subject(String.valueOf(user.getId()))
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(props.accessTokenSeconds())))
            .signWith(key)
            .compact();
}
```

| Builder call | Claim | Value | Why I need it |
| :--- | :--- | :--- | :--- |
| `.id(...)` | `jti` | Random UUID | A unique name for **this one token**, so logout can deny exactly it in Redis |
| `.subject(...)` | `sub` | User id as text | **Who** the token belongs to. The filter loads the user with it. |
| `.issuedAt(...)` | `iat` | Now | When it was made |
| `.expiration(...)` | `exp` | Now + 900 s | Short life (15 minutes) limits the damage if a token is stolen |
| `.signWith(key)` | header `alg` | HS256 | JJWT picks the algorithm from the key size (section 4) |
| `.compact()` | | | Builds the final `header.payload.signature` string |

* JJWT's API uses `java.util.Date`, so I convert from `Instant` with `Date.from(...)`.
* I use **one** `Instant now` for both `iat` and `exp`, so the token lives exactly 900 seconds. The test `accessTokenHasExpectedClaims` checks that.

### What I deliberately do NOT put in the token

* **No `role` claim.** I removed it. The filter loads the user from the database on every request, so a role in the token was never used, and it made the token look trustworthy for something it wasn't. Now a role change or a disabled account takes effect **immediately**, even for tokens already issued.
* **No email, no name, no password hash:** the payload is readable by anyone.

## 6. Verifying a token (`parse`)

```java
public Claims parse(String token) {
    return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
}
```

| Step | What it does |
| :--- | :--- |
| `Jwts.parser()` | Starts a parser builder |
| `.verifyWith(key)` | The token **must** be signed with **this** key |
| `.build()` | Creates the (thread-safe) parser |
| `.parseSignedClaims(token)` | Splits the token, recomputes the signature, compares it, then checks `exp` |
| `.getPayload()` | Returns the `Claims`: `getId()`, `getSubject()`, `getExpiration()`, ... |

`parseSignedClaims` refuses an **unsigned** token (`"alg":"none"`). Because I called `verifyWith` with an HMAC key, it also refuses tokens claiming a different algorithm family. That blocks two classic JWT attacks: "remove the signature" and "switch the algorithm".

### The exceptions it can throw

```
JwtException
 ├── ExpiredJwtException      (signature OK, but exp has passed)
 ├── SignatureException       (payload or signature changed, or a different key)
 ├── MalformedJwtException    (not a JWT at all, e.g. "garbage" or "a.b.c")
 └── UnsupportedJwtException  (e.g. an unsigned token)
IllegalArgumentException      (null or empty token)
```

## 7. Using it in the filter (`JwtAuthenticationFilter`)

```java
try {
    Claims claims = jwtService.parse(header.substring(7));
    if (tdl.isDenied(claims.getId())) { ... "Access token revoked" ... }
    UserPrincipal principal = cds.loadById(Long.parseLong(claims.getSubject()));
    ...
} catch (ExpiredJwtException e) {
    request.setAttribute(AUTH_ERROR, "Access token expired");
} catch (JwtException | IllegalArgumentException | UsernameNotFoundException e) {
    request.setAttribute(AUTH_ERROR, "Invalid access token");
}
```

* `header.substring(7)` removes `"Bearer "` (7 characters).
* **`ExpiredJwtException` must be caught first.** It is a subclass of `JwtException`; if it came second, the general catch would take it and the client would never see "expired".
* Why the client cares: "expired" means **call `/refresh`**, while "invalid" means **log in again**.
* `IllegalArgumentException` also covers `Long.parseLong` on a `sub` that isn't a number, and `UsernameNotFoundException` covers a `sub` for a user that no longer exists. Both become "Invalid access token" (test: `tokenForUnknownSubjectIsRejected`).
* The filter never sends the 401 itself. It saves the reason in `AUTH_ERROR`, and `RestAuthenticationEntryPoint` uses it as `detail` only if the endpoint needs a login.

## 8. Logout: revoking a token that can't be un-signed

A signed JWT stays valid until `exp`, and there is no way to "un-sign" it. So on logout I remember its `jti` in Redis:

```java
Claims claims = jwtService.parse(authHeader.substring(7));
tokenDenylistService.deny(claims.getId(), claims.getExpiration());
```

```java
Duration ttl = Duration.between(Instant.now(), expiresAt.toInstant());
if (ttl.isNegative() || ttl.isZero()) {
    return;
}
redis.opsForValue().set("denylist:" + jti, "1", ttl);
```

* The key `denylist:<jti>` lives only as long as the token would have lived anyway, so Redis cleans up by itself.
* An already expired token is **not** stored: it is already useless.
* The filter checks `tdl.isDenied(claims.getId())` **after** the signature check, so a fake token never causes a Redis lookup.
* If Redis is down, `deny` and `isDenied` log a warning and carry on. Trade-off: a logged-out access token keeps working for at most 15 minutes, but logout and every other request keep working.

## 9. Access token vs refresh token

The refresh token is **not** a JWT, and JJWT isn't involved:

| | Access token | Refresh token |
| :--- | :--- | :--- |
| Format | JWT made by JJWT | 32 random bytes, Base64-URL |
| Lifetime | 15 minutes | 7 days |
| Checked by | Signature + `exp` (no DB) and a user lookup | Database lookup by SHA-256 hash |
| Stored on the server | No (only the `jti` after logout) | Yes, as a hash |
| Revoked by | Redis denylist | `revoked = true`, rotation, reuse detection |

> **Why mix the two:** a JWT can be checked fast without a database lookup, but can't be revoked easily, so it is short-lived. A random refresh token can be revoked instantly in the database, so it can live longer.

## 10. Tests that guard my JJWT code (`AuthTest`)

| Test | Proves |
| :--- | :--- |
| `accessTokenHasExpectedClaims` | `sub`, `jti` and the 900 s lifetime are set, and there is no `role` claim |
| `everyLoginIssuesDifferentTokens` | Every token gets its own `jti` |
| `validSignedTokenIsAccepted` | A token signed with my key works |
| `expiredTokenIsRejected` | "Access token expired" |
| `tokenSignedWithAnotherKeyIsRejected` | A different secret is refused |
| `unsignedTokenIsRejected` | `"alg":"none"` is refused |
| `tamperedSubjectIsRejected` | Changing `sub` to another user's id breaks the signature |
| `malformedTokenIsRejected` | `""`, `"garbage"` and `"a.b.c"` give "Invalid access token" |
| `tokenForUnknownSubjectIsRejected` | Non-numeric or unknown `sub` |
| `refreshTokenIsNotAnAccessToken` | A refresh token can't be used as a bearer token |
| `revokesBothTokens` / `denylistEntryExpiresWithTheAccessToken` | Logout denies the `jti`, with a TTL of at most 900 s |

## 11. Things I could add later

* **Clock skew:** `Jwts.parser().clockSkewSeconds(30)` would allow small clock differences between servers. Not needed while one server both creates and checks tokens.
* **Issuer and audience:** `.issuer("support-ticket-api")` when creating and `.requireIssuer(...)` when parsing, so a token made for another app with the same secret would be refused.
* **Key rotation:** a `kid` header, plus keeping the old key for verifying until its tokens expire.
* **Build the parser once:** `parse()` currently builds a new parser on every request. It could be built once in the constructor and stored in a field, because it is thread-safe.

# Spring Boot Notes — Entities, Exceptions & DispatcherServlet

Questions and answers from my Support Ticket API learning session.

---

## Q1. What are these imports and when do I use them?

```java
import jakarta.persistence.*;
import lombok.AccessLevel;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.springframework.data.annotation.CreatedDate;
```

### 1. `jakarta.persistence.*` — JPA annotations

- **JPA (Jakarta Persistence API)** is a *specification*: annotations that describe how a Java class maps to a table.
- **Hibernate** is the *implementation* that reads them and generates SQL.

| Annotation | Meaning |
|---|---|
| `@Entity` | This class is a table |
| `@Table(name = "users")` | Table name |
| `@Id` | Primary key |
| `@GeneratedValue(strategy = GenerationType.IDENTITY)` | DB auto-increments the ID |
| `@Column(nullable = false, unique = true, length = 100)` | Column rules |
| `@Enumerated(EnumType.STRING)` | Store enum as text (always use STRING) |
| `@ManyToOne`, `@OneToMany`, `@JoinColumn` | Relationships |
| `@MappedSuperclass` | Parent class whose fields are inherited, not a table itself |
| `@EntityListeners` | Attach a listener that runs on persist/update |

- **`jakarta` vs `javax`:** Spring Boot 3+ uses `jakarta`. Tutorials with `javax` are Spring Boot 2.
- Prefer explicit imports over `*`.

### 2. `@NoArgsConstructor(access = AccessLevel.PROTECTED)` — Lombok

Generates `protected User() {}`. See Q2 for the full explanation.

Lombok rule for entities: **don't use `@Data`** (equals/hashCode/toString break with lazy relations). Use `@Getter` and add setters only where needed.

### 3. `AuditingEntityListener` — Spring Data JPA

A hook that runs before insert/update and fills:
- `@CreatedDate` — once, on insert
- `@LastModifiedDate` — on every save
- `@CreatedBy` / `@LastModifiedBy` — current user (needs an `AuditorAware` bean, later with Security)

Needs **two** things:

```java
@EntityListeners(AuditingEntityListener.class)
```

```java
@Configuration
@EnableJpaAuditing
public class JpaConfig {
}
```

⚠️ Forgetting `@EnableJpaAuditing` → dates stay `null` silently → insert fails if `nullable = false`.
💡 Keep `@EnableJpaAuditing` in its own config class, not the main class (otherwise `@WebMvcTest` breaks).

### 4. `@CreatedDate`

Marks the field the listener fills with the creation time. Package is `org.springframework.data.annotation` (generic Spring Data, works with Mongo too).

```java
@CreatedDate
@Column(nullable = false, updatable = false)
private Instant createdAt;
```

- `updatable = false` → never changes after insert.
- Use `Instant` (UTC) instead of `LocalDateTime` (no timezone).
- Alternative: Hibernate's `@CreationTimestamp` / `@UpdateTimestamp` — simpler but Hibernate-only and no `@CreatedBy`. Pick one approach per project.

### Full example

```java
@Getter
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(nullable = false)
    private Instant updatedAt;
}
```

```java
@Getter
@Entity
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseEntity {

    @Column(nullable = false, length = 100)
    private String fullName;

    @Column(nullable = false, unique = true, length = 150)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    public User(String fullName, String email, String passwordHash, Role role) {
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
    }
}
```

| Import | From | Job |
|---|---|---|
| `jakarta.persistence.*` | JPA (run by Hibernate) | Map class → table |
| `@NoArgsConstructor(PROTECTED)` | Lombok | Empty constructor for Hibernate, blocked for my code |
| `AuditingEntityListener` | Spring Data JPA | Engine that fills audit fields |
| `@CreatedDate` | Spring Data (common) | Marks which field gets the creation time |

---

## Q2. I already wrote a constructor in `User`. Why do I still need `@NoArgsConstructor`?

```java
public User(String fullName, String email, String passwordHash, Role role) { ... }
```

### The Java rule

- If you write **no** constructor, Java adds an empty `public User() {}` for you.
- **As soon as you write your own constructor, Java stops adding the empty one.**

So now `new User()` doesn't exist anymore.

### Why that breaks Hibernate

When loading a row from the DB, Hibernate always:
1. Calls `new User()` (empty constructor, via reflection)
2. Sets each field from the row

It doesn't know your 4-arg constructor. Without an empty one:

```
No default constructor for entity: User
```

### What the annotation adds

After compilation the class effectively has **two** constructors:

```java
protected User() {
}

public User(String fullName, String email, String passwordHash, Role role) {
    this.fullName = fullName;
    this.email = email;
    this.passwordHash = passwordHash;
    this.role = role;
}
```

| Constructor | Used by | Why |
|---|---|---|
| `protected User()` | Hibernate only | Load rows from DB |
| `public User(...)` | My services | Create a new, valid user |

`protected` = Hibernate can still reach it, but my code can't create an empty, invalid user.
Writing `protected User() {}` by hand does exactly the same thing.

---

## Q3. Why `super(message)` in my custom exception?

```java
public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
```

### The parent chain

```
ResourceNotFoundException
   └── RuntimeException
         └── Exception
               └── Throwable   ← owns the "message" field and getMessage()
```

- My class has no `message` field — `Throwable` does.
- The only way to set it is through the parent's constructor.
- **Constructors are not inherited**, so I must call it explicitly → `super(message)`.

### Without it

Java silently inserts `super()` (no arguments), so:

```java
throw new ResourceNotFoundException("User with id 5 not found");
```

→ `ex.getMessage()` returns **`null`**, and the API would return `"detail": null`.

### Rule

When a child object is created, the parent part is built first. `super(...)` chooses **which** parent constructor builds it and with what data.

---

## Q4. What is `@RestControllerAdvice`, how does it link to my exception, and what is `ProblemDetail`?

```java
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        pd.setTitle("Resource not found");
        return pd;
    }
}
```

### `@RestControllerAdvice`

- Normally `@ExceptionHandler` works only inside the controller where it's written.
- `@RestControllerAdvice` = **handlers in this class apply to ALL controllers**.
- It is `@ControllerAdvice` (global) + `@ResponseBody` (return value → JSON).

### The full journey — `GET /api/users/5` (user doesn't exist)

**1. Service throws**

```java
public User getById(Long id) {
    return userRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("User with id " + id + " not found"));
}
```

`super(message)` stores the text.

**2. Exception travels up uncaught**

```
UserService.getById()    → throws
UserController.getUser() → doesn't catch
DispatcherServlet        → Spring catches it here
```

**3. Spring finds the handler** — checks the controller, then `@RestControllerAdvice` classes. `@ExceptionHandler(ResourceNotFoundException.class)` is the "address" that links the exception to the method.

**4. Spring calls the handler** with the same exception object → `ex.getMessage()` works because of `super(message)`.

**5. Return value → JSON response**

```
HTTP/1.1 404 Not Found
Content-Type: application/problem+json
```

```json
{
  "type": "about:blank",
  "title": "Resource not found",
  "status": 404,
  "detail": "User with id 5 not found",
  "instance": "/api/users/5"
}
```

✅ Yes — `return pd` goes back to the caller as JSON. The HTTP status comes from the `ProblemDetail` itself, no `ResponseEntity` needed.

### `ProblemDetail`

Spring 6 / Boot 3 class for the **standard error format RFC 9457**, so every API error has the same shape.

| Field | Meaning | Set by |
|---|---|---|
| `type` | URI identifying the error type | default `about:blank` |
| `title` | Short general summary | `setTitle` |
| `status` | HTTP status | `forStatusAndDetail` |
| `detail` | Specific message | `forStatusAndDetail` |
| `instance` | Request path | Spring |

Custom fields:

```java
pd.setProperty("timestamp", Instant.now());
pd.setProperty("errorCode", "USER_NOT_FOUND");
```

### `extends ResponseEntityExceptionHandler`

- Spring throws its own exceptions (bad JSON, wrong HTTP method, `@Valid` failures, missing params…).
- This base class **already handles them** and returns `ProblemDetail` too.
- My exceptions → my `@ExceptionHandler` methods. Spring's exceptions → the parent. Same JSON shape for both.
- For validation errors: **override** `handleMethodArgumentNotValid`.

⚠️ Don't also write `@ExceptionHandler(MethodArgumentNotValidException.class)` — the parent already handles it → "ambiguous handler" error at startup.

### Summary

```
throw new ResourceNotFoundException("...")   ← super(message) stores the text
        ↓ travels up, uncaught
DispatcherServlet catches it
        ↓ searches @RestControllerAdvice for matching @ExceptionHandler
handleNotFound(ex) runs                      ← ex.getMessage() reads the text
        ↓ returns ProblemDetail
Jackson → JSON, status 404                   ← client receives it
```

---

## Q5. ⭐ `DispatcherServlet` — is it responsible for incoming and outgoing requests?

**Yes.** `DispatcherServlet` is the **Front Controller** of Spring MVC:

- **Every** HTTP request enters through it.
- **Every** response leaves through it.
- My controllers never talk to the network — the servlet calls my code in the middle.

### The flow of one request

```
Client
  ↓  GET /api/users/5
Tomcat (embedded server)
  ↓
Filters                          ← e.g. Spring Security
  ↓
DispatcherServlet
  1. HandlerMapping              → which controller method matches /api/users/5?
  2. Read the request            → @PathVariable, @RequestBody JSON → Java objects
  3. Call my controller          → UserController.getUser(5)
       ↓ normal return  → step 4
       ↓ exception      → HandlerExceptionResolver → my @RestControllerAdvice
  4. HttpMessageConverter        → Java object → JSON (Jackson)
  ↓
Response back to client
```

| Component | Job |
|---|---|
| `HandlerMapping` | Matches URL + HTTP method to a controller method (`@GetMapping`, ...) |
| Argument resolvers | Turn request parts into method parameters (`@PathVariable`, `@RequestBody`, ...) |
| `HandlerExceptionResolver` | On exception, finds the matching `@ExceptionHandler` |
| `HttpMessageConverter` | Converts the return value to JSON (Jackson) |

Annotations like `@GetMapping`, `@RequestBody`, `@ExceptionHandler` are **instructions that `DispatcherServlet` reads**.

Both paths end in the same place (step 4):
- **Success** → controller returns `UserResponse` → JSON, 200
- **Error** → handler returns `ProblemDetail` → JSON, 404

### ⚠️ The important limit — Filters run BEFORE `DispatcherServlet`

`@RestControllerAdvice` only catches exceptions thrown **inside** `DispatcherServlet` (controllers, services, repositories).

**Spring Security is a chain of filters** → auth failures (bad JWT, no token, wrong role) happen **before** the request reaches `DispatcherServlet` → `GlobalExceptionHandler` **never sees them**.

For the security phase, handle them separately:

| Status | Case | Handler |
|---|---|---|
| 401 | Not logged in / bad token | `AuthenticationEntryPoint` |
| 403 | Logged in but not allowed | `AccessDeniedHandler` |

Make both return a `ProblemDetail` so all errors keep the same JSON shape.

### One-line memory

> **Filters → DispatcherServlet → Controller → Service → Repository**, and back. `@RestControllerAdvice` lives inside DispatcherServlet's world; Security filters live outside it.

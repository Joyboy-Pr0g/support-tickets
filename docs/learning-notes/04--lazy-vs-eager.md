# Hibernate Fetching Strategies, Proxies & The N+1 Problem

## 1. What is Lazy Loading?

**Lazy loading** means Hibernate delays loading a related entity or collection from the database until your code **actually accesses it** (for example, by calling `user.getOrders().size()`).

* When you initially load the parent entity (`User`), Hibernate leaves the child collection (`orders`) unloaded in memory and puts a lightweight placeholder there instead.
* **Benefit:** Saves memory and avoids unnecessary database queries when you only need the parent object.

## 2. What is Eager Loading?

**Eager loading** means Hibernate loads the related entity or collection **immediately** at the exact same time it loads the parent entity—even if your code never touches that relationship.

* Hibernate typically achieves this by issuing an immediate `LEFT OUTER JOIN` in the initial `SELECT` query, or by firing extra `SELECT` statements right away.

## 3. Default JPA Fetch Strategies

JPA assigns default fetch types based on whether the relationship points to a single object or a collection:

| Relationship | JPA Default | Why JPA Chose This |
| :--- | :---: | :--- |
| **`@OneToOne`** | **EAGER** | Fetching one single related row is usually cheap. |
| **`@ManyToOne`** | **EAGER** | Fetching one parent row (e.g., `Order` $\rightarrow$ `User`) is usually cheap. |
| **`@OneToMany`** | **LAZY** | A parent could have thousands of children—loading all of them automatically is dangerous. |
| **`@ManyToMany`** | **LAZY** | Collections on both sides can easily explode in size. |

> **Best Practice:** Even though `@ManyToOne` and `@OneToOne` default to `EAGER`, most experienced Spring/Hibernate developers explicitly override them to `FetchType.LAZY` (`@ManyToOne(fetch = FetchType.LAZY)`) and fetch relationships on demand per query.

## 4. What is a Proxy?

A **proxy** is a fake, runtime-generated subclass of your entity that Hibernate creates behind the scenes (using ByteBuddy) to make lazy loading possible.

Suppose `Order` has a lazy `@ManyToOne` relationship to `User`:

1. When you load an `Order`, Hibernate sets `order.user` to a **`User$HibernateProxy`** object instead of a real `User`.
2. This proxy only knows one piece of real data: the foreign key (`user_id = 42`). All other fields (`name`, `email`) are `null` inside the proxy.
3. The moment your code calls `order.getUser().getEmail()`, the proxy intercepts the method call, wakes up, runs `SELECT * FROM users WHERE id = 42` against the database, populates the real data, and returns the email.

*(For `@OneToMany` and `@ManyToMany` collections, Hibernate uses its own wrapper classes like `PersistentBag` or `PersistentSet` to act as collection proxies).*

## 5. What is `LazyInitializationException`?

`LazyInitializationException` happens when your code tries to trigger a lazy proxy **after the Hibernate Persistence Context (`Session` / `@Transactional` method) has already closed**.

### How it happens in practice:

```java
// 1. Inside Service (@Transactional opens and closes here)
@Transactional
public User getUser(Long id) {
    return userRepository.findById(id).orElseThrow(); 
    // `user.getOrders()` is a LAZY proxy. Transaction ends -> DB connection closes -> `user` is now DETACHED.
}

// 2. Outside Service (e.g., in a Controller or JSON Serializer like Jackson)
public void printOrders() {
    User user = userService.getUser(1L);
    
    // CRASH! Hibernate tries to run `SELECT * FROM orders...` to initialize the proxy,
    // but there is no active database session left.
    user.getOrders().size(); // Throws org.hibernate.LazyInitializationException
}
```

**How to fix it:** Fetch the needed relationships *before* the transaction closes using `JOIN FETCH` in JPQL, `@EntityGraph`, or by mapping to a DTO inside the `@Transactional` service method.

## 6. When Does Hibernate Execute SQL?

Hibernate tries to delay SQL execution as long as possible (a behavior called **transactional write-behind**) to batch statements and optimize performance. It executes SQL in these moments:

1. **Immediate Reads:** When you call `findById()`, custom repository queries, or trigger an uninitialized lazy proxy.
2. **Transaction Commit (Flush):** Just before a `@Transactional` method finishes and commits, Hibernate "flushes" the Persistence Context—running queued `INSERT`, `UPDATE` (from dirty checking), and `DELETE` statements.
3. **Before Executing a Query:** If you modify an entity in memory (`user.setStatus("blocked")`) and then run a query (`userRepository.findByStatus("blocked")`) in the *same* transaction, Hibernate flushes the pending `UPDATE` first so the query returns accurate results.
4. **Explicit `flush()`:** When you manually call `entityManager.flush()` or `repository.saveAndFlush()`.
5. **`GenerationType.IDENTITY` Inserts:** When saving a new entity whose ID is auto-incremented by the database (`IDENTITY`), Hibernate must run `INSERT` immediately upon `save()` just to get the generated primary key back.

## 7. How Can Eager Fetching Contribute to Performance Problems?

Marking relationships as `EAGER` creates hidden, uncontrollable overhead:

* **Over-fetching (Wasted Memory & Bandwidth):** If `User` eagerly loads `Profile`, `Settings`, `Roles`, and `Department`, every simple query like `findById(1L)` drags massive amounts of unused columns and rows across the network—even when you only wanted the user's username.
* **Cartesian Product Explosion:** If an entity eagerly joins two `@OneToMany` collections at the same time (e.g., 50 orders $\times$ 20 addresses), SQL `JOIN` multiplies the rows ($50 \times 20 = 1,000$ duplicate rows returned for a single user), tanking database and JVM memory performance.
* **Rigid Behavior:** Once a relationship is hardcoded as `FetchType.EAGER` on the entity class, you **cannot** easily turn it off for queries that don't need it.

## 8. How Does the N+1 Problem Happen?

The **N+1 Query Problem** happens when Hibernate executes **1 query** to fetch a list of $N$ parent entities, and then fires **$N$ separate queries** (one per parent) to fetch their related entities.

It commonly happens with **both** `LAZY` and `EAGER` fetching when running JPQL queries like `userRepository.findAll()`:

1. **Query 1 (The "1"):** Hibernate runs `SELECT * FROM users;` and gets back **100 users** ($N = 100$).
2. **Queries 2 to 101 (The "N"):**
   * **If `orders` is `LAZY`:** You loop through the 100 users and call `user.getOrders()`. Each iteration wakes up a proxy and runs `SELECT * FROM orders WHERE user_id = ?`.
   * **If `orders` (or `@ManyToOne` `department`) is `EAGER`:** JPQL `SELECT u FROM User u` doesn't automatically add a `JOIN` unless you tell it to. Because the field is marked `EAGER`, Hibernate immediately runs 100 extra `SELECT` queries right after `findAll()` finishes just to satisfy the eager rule!

**Result:** Instead of 1 fast query, your app hits PostgreSQL **101 times** for a single request.

### The Fix (`JOIN FETCH`):

Tell Hibernate to fetch both tables in a single SQL `JOIN`:

```java
@Query("SELECT u FROM User u LEFT JOIN FETCH u.orders")
List<User> findAllWithOrders();
```

# Mapping Entities to DTOs Inside `@Transactional`

Returning raw `@Entity` objects directly from a REST controller allows JSON serializers (such as Jackson) to invoke every getter on the entity, which can trigger a `LazyInitializationException` or an accidental $N+1$ query storm. Mapping entities to purpose-built DTOs inside your `@Transactional` service prevents both issues.

## 1. Create Purpose-Built DTOs

Define plain Java `record` types containing only the exact fields required by each endpoint:

```java
// For the admin user list (no orders or payments needed!)
public record UserSummaryDto(Long id, String name, String email) {}

// For the admin user details screen (when orders ARE needed)
public record OrderDto(Long id, BigDecimal total) {}
public record UserWithOrdersDto(Long id, String name, String email, List<OrderDto> orders) {}
```

## 2. Map Inside Your `@Transactional` Service

Perform the DTO conversion while the Persistence Context is still open, and use `LEFT JOIN FETCH` when related collections are needed:

```java
@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    // Screen 1: Admin user list (Fast - 1 query on `users` table only)
    @Transactional(readOnly = true)
    public List<UserSummaryDto> getAllUsersForAdmin() {
        return userRepository.findAll().stream()
                .map(user -> new UserSummaryDto(
                        user.getId(),
                        user.getName(),
                        user.getEmail()
                ))
                .toList(); 
        // Jackson only sees UserSummaryDto—it has no getOrders() getter to trigger!
    }

    // Screen 2: Admin user details with orders (1 query using LEFT JOIN FETCH)
    @Transactional(readOnly = true)
    public List<UserWithOrdersDto> getAllUsersWithOrders() {
        return userRepository.findAllWithOrders().stream()
                .map(user -> new UserWithOrdersDto(
                        user.getId(),
                        user.getName(),
                        user.getEmail(),
                        user.getOrders().stream()
                                .map(order -> new OrderDto(order.getId(), order.getTotal()))
                                .toList()
                ))
                .toList();
    }
}
```

## 3. Clean Controller

Expose only the DTOs from your REST endpoints:

```java
@RestController
@RequestMapping("/admin/users")
public class AdminUserController {

    private final UserService userService;

    public AdminUserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public List<UserSummaryDto> listUsers() {
        return userService.getAllUsersForAdmin();
    }

    @GetMapping("/with-orders")
    public List<UserWithOrdersDto> listUsersWithOrders() {
        return userService.getAllUsersWithOrders();
    }
}
```

## Why This Solves Everything at Once

1. **Zero `LazyInitializationException`:** Any lazy fields you *do* want are accessed while the `@Transactional` session is still open.
2. **Zero accidental $N+1$ queries:** Jackson only serializes the DTO's fields, so it can never accidentally touch an unloaded relationship.
3. **Better security & API stability:** You never accidentally leak sensitive entity columns (like `passwordHash`), and changing your database schema won't silently break your REST API contract.
4. **Extra performance (`readOnly = true`):** Adding `@Transactional(readOnly = true)` tells Hibernate not to keep hidden snapshots for dirty checking, cutting memory usage in half for read endpoints.
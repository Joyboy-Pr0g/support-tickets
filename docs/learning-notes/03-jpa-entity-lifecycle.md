# JPA Entity Lifecycle

This passage from the Hibernate/JPA documentation explains how Java objects (entities) are tracked in memory before, during, and after being saved to a database.

## The Core Concept: What is a "Persistence Context"?

Think of the **Persistence Context** (`EntityManager` in JPA or `Session` in Hibernate) as a **live staging area** or "shopping cart" sitting between your Java application and your database.

While an object is inside this staging area, Hibernate actively watches it for changes and automatically syncs those changes with the database when the transaction finishes.

## The 4 Entity States

Every database object in your Java code is in one of four states depending on two questions: **Does it have a database ID?** and **Is Hibernate currently watching it?**

| State | Has DB ID? | Watched by Persistence Context? | Plain-English Meaning |
| :--- | :---: | :---: | :--- |
| **1. Transient** | No | No | **Brand new.** You just created it with `new User()`. The database has no idea it exists, and Hibernate isn't tracking it yet. |
| **2. Managed (Persistent)** | Yes | Yes | **Live & tracked.** You either saved it (`persist()`) or loaded it from the DB (`find()`). Any changes you make via setters (`user.setName("Ali")`) are automatically saved to the DB at commit time without needing an explicit `update()` call. |
| **3. Detached** | Yes | No | **Disconnected.** It *used* to be Managed and still exists in the database with an ID, but the staging area closed (e.g., the transaction or web request ended). If you modify it now, Hibernate won't notice or save the changes unless you re-attach it (`merge()`). |
| **4. Removed** | Yes | Yes | **Marked for deletion.** Still in the staging area, but flagged to be deleted (`remove()`). When the transaction commits, Hibernate runs a `DELETE` SQL query and removes it from the database. |

## How Methods Move Entities Between States

Almost every method on `EntityManager` or `Session` simply moves an object from one box to another:

* `new User()` $\rightarrow$ Starts as **Transient**
* `entityManager.persist(user)` $\rightarrow$ Moves from **Transient** to **Managed** *(Note: The doc says "may or may not physically exist in the database yet" because Hibernate often waits until the transaction commits to actually fire the SQL `INSERT` statement).*
* `entityManager.find(User.class, 1L)` $\rightarrow$ Loads directly from DB into **Managed**
* `entityManager.close()` / `detach(user)` $\rightarrow$ Moves from **Managed** to **Detached**
* `entityManager.merge(user)` $\rightarrow$ Moves from **Detached** back to **Managed**
* `entityManager.remove(user)` $\rightarrow$ Moves from **Managed** to **Removed**


# Spring Data JPA Queries (Node.js ORM Comparison)

In Spring Data JPA, you do not need to write custom SQL or JPQL queries for standard database filters. Similar to Node.js ORMs (TypeORM, Prisma, Sequelize), Spring generates the underlying PostgreSQL queries automatically using **method naming conventions** or **Query by Example**.

## Side-by-Side Comparison

### 1. Node.js (TypeORM / Prisma Style)

```typescript
// You pass an object describing the filter
async blockedUsers(id: string) {
  return await userRepo.find({
    where: { id, status: "blocked" }
  });
}
```

### 2. Spring Data JPA (Method Name Derivation)

In `UserRepository.java`, you declare only the method signature—**no `@Query`, no SQL, and no method body**:

```java
public interface UserRepository extends JpaRepository<User, Long> {

    // Spring reads the method name and automatically builds:
    // SELECT * FROM users WHERE id = ? AND status = ?
    List<User> findByIdAndStatus(Long id, String status);
}
```

And in `UserService.java`:

```java
public List<User> blockedUsers(Long id) {
    return userRepository.findByIdAndStatus(id, "blocked");
}
```

## Method Name Cheat Sheet

Spring parses the keywords after `findBy` and translates them directly into PostgreSQL `WHERE` clauses:

| Node.js `where` Object | Spring Data Method Name | Generated PostgreSQL `WHERE` |
| :--- | :--- | :--- |
| `where: { status: "blocked" }` | `findByStatus(String status)` | `WHERE status = $1` |
| `where: { id, status }` | `findByIdAndStatus(Long id, String status)` | `WHERE id = $1 AND status = $2` |
| `where: { status: Not("blocked") }` | `findByStatusNot(String status)` | `WHERE status <> $1` |
| `where: { age: MoreThan(18) }` | `findByAgeGreaterThan(int age)` | `WHERE age > $1` |
| `where: { email: In([...]) }` | `findByEmailIn(List<String> emails)` | `WHERE email IN ($1, ...)` |
| `where: { name: ILike("%ali%") }` | `findByNameContainingIgnoreCase(String name)` | `WHERE UPPER(name) LIKE UPPER('%ali%')` |

## Dynamic `where` Objects (Query by Example)

When dealing with optional or dynamic filters—where passing `null` fields should be ignored rather than creating long method names—Spring Data JPA provides **Query by Example (`Example`)**:

```java
public List<User> findBlockedUsersDynamic(Long id) {
    // 1. Create a probe object with only the fields you want to filter by
    User probe = new User();
    probe.setId(id);
    probe.setStatus("blocked"); // Any null fields are automatically ignored

    // 2. Pass the example to the built-in findAll() method
    return userRepository.findAll(Example.of(probe));
}
```

This behaves similarly to passing `{ where: { id, status: "blocked" } }` in TypeORM or Prisma, works out of the box with PostgreSQL, and returns entities in the **Managed** state when called inside a `@Transactional` method.
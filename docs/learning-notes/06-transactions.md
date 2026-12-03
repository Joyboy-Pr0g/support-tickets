# Transactions

How transactions work in Spring, using the code in this project as the examples.

## 1. What a transaction is

A **transaction** is a group of database statements that either **all succeed (commit)** or **all get undone (rollback)**. The database never keeps half of it.

> **In this project:** when a user deletes another user, the `DELETE` on `users` and the cascade `DELETE` on `refresh_tokens` happen in one transaction. Either both rows go, or neither does.

## 2. How `@Transactional` works: the proxy

Spring does not change my class. It wraps the bean in a **proxy**. When another bean calls a `@Transactional` method, the call goes through the proxy first:

1. The proxy opens a transaction (and a Hibernate persistence context).
2. It calls my real method.
3. If the method returns normally, it **commits**. If it throws, it **rolls back** (see the rules in section 4).

Consequences of the proxy:

| Rule | Why |
| :--- | :--- |
| Only calls **from another bean** start a transaction | `this.otherMethod()` skips the proxy, so its `@Transactional` is ignored (**self-invocation**). |
| Put it on **public** methods | A private method is never called through the proxy, so its annotation does nothing. |
| Creating the object with `new` gives **no transaction** | In `UserTest` I build `new AdminInitializer(...)` and call `run()` directly, so no transaction wraps it. That works only because every repository call has its own transaction. |

> **Import trap:** always `org.springframework.transaction.annotation.Transactional`, never `jakarta.transaction.Transactional`. Only Spring's version supports `readOnly`, `noRollbackFor` and the other options I use.

## 3. `readOnly = true` on the whole service

```java
@Service
@Transactional(readOnly = true)
public class UserService {

    @Transactional
    public UserResponse update(Long id, UpdateUserRequest request) { ... }
}
```

* The class-level annotation is the **default** for every method: reads like `getById` and `list` run read-only.
* A method-level `@Transactional` **overrides** it for writes (`create`, `update`, `changeUserRole`, `delete`).
* `readOnly` tells Hibernate to skip dirty checking and lets the driver mark the connection read-only. It is faster, and an accidental write fails loudly instead of being saved.

## 4. Rollback rules

| What is thrown | Default behaviour |
| :--- | :--- |
| `RuntimeException` (unchecked) or `Error` | **Rollback** |
| Checked `Exception` | **Commit** (surprising, so be careful) |

I can change the default per method. `RefreshTokenService.consume` must **keep** its writes even when it throws:

```java
@Transactional(noRollbackFor = InvalidTokenException.class)
public User consume(String rawToken) {
    ...
    if (refreshToken.isRevoked()) {
        repository.revokeAllByUserId(id);
        throw new InvalidTokenException("Invalid refresh token");
    }
    ...
}
```

> **Why:** a reused refresh token means it was probably stolen, so I revoke **all** the user's sessions and then reject the request. Without `noRollbackFor`, throwing the exception would roll back the `revokeAllByUserId` update, and the attacker's sessions would stay valid.

## 5. Dirty checking and flush

Inside a transaction, an entity loaded with `findById` is **managed**. If I change it with a setter, Hibernate notices at **flush** time and writes the `UPDATE` itself. I never call `save()` again (see `problems-and-solutions.md`, section 3).

**Flush** means "send pending SQL now". It normally happens at commit, which is **after** my method returns.

> **Bug I hit:** `PUT /api/users/me` returned the **old** `updatedAt`. `@LastModifiedDate` is set by `AuditingEntityListener` during flush, but I built the response before the flush happened.
>
> **Fix:** flush first, then map.
> ```java
> user.setFullName(request.fullName());
> userRepo.flush();
> return userMapper.toResponse(user);
> ```

## 6. Bulk updates with `@Modifying`

A JPQL `update` skips the persistence context and goes straight to the database:

```java
@Modifying(flushAutomatically = true, clearAutomatically = true)
@Query("update RefreshToken t set t.revoked = true where t.id = :id and t.revoked = false")
int revokeIfActive(@Param("id") Long id);
```

| Option | What it does | Why I need it |
| :--- | :--- | :--- |
| `flushAutomatically` | Flushes pending changes **before** the update | The update must see everything this transaction already changed. |
| `clearAutomatically` | Clears the persistence context **after** the update | Entities in memory would still say `revoked = false`, so they are stale. Clearing them makes the next read come from the database. |
| Return `int` | Number of rows changed | This is how I detect a race (section 7). |

A `@Modifying` query must run **inside a transaction**. In tests I call it through a `TransactionTemplate`:

```java
new TransactionTemplate(transactionManager).execute(status -> refreshTokenRepository.revokeIfActive(id));
```

> **Side effect of `clearAutomatically`:** after the update, `user` in `consume()` is **detached**. That is fine here, because `user.isEnabled()` already loaded its fields before the clear.

## 7. Concurrency: when two transactions run at the same time

PostgreSQL's default isolation level is **READ COMMITTED**: each statement only sees data that other transactions already committed.

### Problem: two refresh requests with the same token

```
Request A: read token -> revoked = false
Request B: read token -> revoked = false   (A hasn't committed yet)
Request A: revoke, issue new tokens
Request B: revoke, issue new tokens         -> one token used twice, no reuse alarm
```

"Read, check, then write" is not safe, because both requests pass the check.

### Solution: a conditional update (compare-and-set)

```java
int updated = repository.revokeIfActive(refreshToken.getId());
if (updated == 0) {
    repository.revokeAllByUserId(id);
    throw new InvalidTokenException("Invalid refresh token");
}
```

* `... where t.id = :id and t.revoked = false` puts the check and the write in **one statement**.
* The row lock makes the second request **wait** for the first. PostgreSQL then re-checks the `WHERE` against the new row, sees `revoked = true`, and changes **0 rows**.
* `0` means "someone else used this token first", so I treat it as reuse.

> **Tests:** `concurrentUseSucceedsOnlyOnce` sends 4 parallel requests and expects exactly one 200. The `RevokeIfActive` tests check the `1 then 0` result directly, and use a mock repository that returns `0` to force the losing path every time.

### Same idea for duplicate emails

`normalizeAndCheckEmail` checks `existsByEmailIgnoreCase` and then inserts. Two parallel registrations can both pass that check. The **unique index** `uq_users_email ON users (LOWER(email))` is the real guard: the second insert fails, and `GlobalExceptionHandler` turns the `DataIntegrityViolationException` into **409**. Test: `concurrentRegistrationsCreateOnlyOneUser`.

> **Lesson:** a check in Java is for a nice error message. The database constraint is what keeps the data correct.

## 8. Keep external systems out of DB transactions

Redis is not part of the database transaction. If I call it inside a `@Transactional` method:

* A Redis failure throws, which **rolls back** my database work too.
* A slow Redis keeps the database connection and row locks busy.
* If the DB transaction rolls back **after** the Redis call, Redis already has the change. There is no rollback for Redis.

> **In this project:** `AuthService.logout` is **not** `@Transactional`. `refreshTokenService.revoke()` commits first in its own transaction, and only then do I call `tokenDenylistService.deny()`. `deny()` also catches `DataAccessException`, so a Redis outage logs a warning, and logout still returns 204 with the refresh token revoked.

## 9. Quick checklist

* Spring's `@Transactional`, on public methods, called from another bean.
* Class-level `readOnly = true`, method-level `@Transactional` for writes.
* Need writes to survive an exception? `noRollbackFor`.
* Need fresh `@LastModifiedDate` in the response? `flush()` first.
* Concurrent requests? Use a conditional `UPDATE ... WHERE` plus its row count, or a unique constraint. Never "read, check, then write".
* No Redis, HTTP or email calls inside a DB transaction.

# JPA Relationships & Best Practices Summary

## 1. Core Concepts: Owning Side vs. Inverse Side

In JPA, relational databases use a single **foreign key** (or join table) to link rows, whereas bidirectional Java models use **two object references**.

* **Owning Side:** The entity whose database table holds the **foreign key** column (or the side chosen to manage the join table in `@ManyToMany`). It is the **source of truth**—JPA inspects **only** the owning side when generating `INSERT` or `UPDATE` SQL for foreign keys.
  * `@OneToMany` / `@ManyToOne`: The **`@ManyToOne`** side is always the owning side.
  * `@OneToOne`: Whichever entity's table holds the foreign key column.
  * `@ManyToMany`: Either entity can be chosen as the owning side (`@JoinTable`).
* **Inverse Side (`mappedBy`):** Marks the non-owning side of a bidirectional relationship. It tells JPA that the relationship is already mapped by a field on the owning entity and not to create a duplicate foreign key or join table.

### Java Synchronization Rule
Plain Java does not automatically keep bidirectional references in sync. Updating only the owning side updates the database, but leaves the in-memory object graph stale within the current transaction and can break `cascade` or `orphanRemoval`. Always use helper methods on the parent entity:

```java
// OWNING SIDE (holds foreign key "department_id")
@Entity
public class Employee {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private Department department;
}

// INVERSE SIDE
@Entity
public class Department {
    @OneToMany(mappedBy = "department", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Employee> employees = new ArrayList<>();

    public void addEmployee(Employee employee) {
        employees.add(employee);
        employee.setDepartment(this);
    }

    public void removeEmployee(Employee employee) {
        employees.remove(employee);
        employee.setDepartment(null);
    }
}
```

### Cascade & Orphan Removal Rules
* **`cascade = CascadeType.REMOVE`:** Portable only on `@OneToOne` and `@OneToMany` associations (deleting a parent deletes its children).
* **`orphanRemoval = true`:** Stronger than `CascadeType.REMOVE`. Deletes a child entity whenever it is **disconnected** from its parent (e.g., removed from the collection or set to `null`), even if the parent is not deleted. Never reassign a removed orphan to another parent.

---

## 2. Cardinality & Directionality Quick Reference

| Cardinality | Unidirectional | Bidirectional |
| :--- | :--- | :--- |
| **One-to-One** | Only `User` has `@OneToOne` `UserProfile`. | `User` (`@JoinColumn`) + `UserProfile` (`mappedBy`). |
| **Many-to-One** | `Order` has `@ManyToOne` `Customer` **(Recommended default)**. | Covered by bidirectional One-to-Many below. |
| **One-to-Many** | `Department` has `@OneToMany` `List<Employee>` (rare; causes extra SQL `UPDATE`s). | `Department` (`mappedBy`) + `Employee` (`@ManyToOne`). |
| **Many-to-Many** | `Student` has `@ManyToMany` `@JoinTable` `Set<Course>`. | `Student` (`@JoinTable`) + `Course` (`mappedBy`). |

### Code Examples

#### One-to-One (Bidirectional)
```java
@Entity
public class User {
    @Id @GeneratedValue
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "profile_id") // OWNING SIDE
    private UserProfile profile;
}

@Entity
public class UserProfile {
    @Id @GeneratedValue
    private Long id;

    @OneToOne(mappedBy = "profile") // INVERSE SIDE
    private User user;
}
```

#### Many-to-One (Unidirectional — Recommended Default)
```java
@Entity
public class Order {
    @Id @GeneratedValue
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id") // Foreign key in 'orders' table
    private Customer customer;
}

@Entity
public class Customer {
    @Id @GeneratedValue
    private Long id;
    private String name;
    // No @OneToMany collection needed
}
```

#### Many-to-Many (Bidirectional)
```java
@Entity
public class Student {
    @Id @GeneratedValue
    private Long id;

    @ManyToMany
    @JoinTable(
        name = "student_course",
        joinColumns = @JoinColumn(name = "student_id"),
        inverseJoinColumns = @JoinColumn(name = "course_id")
    )
    private Set<Course> courses = new HashSet<>(); // OWNING SIDE
}

@Entity
public class Course {
    @Id @GeneratedValue
    private Long id;

    @ManyToMany(mappedBy = "courses") // INVERSE SIDE
    private Set<Student> students = new HashSet<>();
}
```

---

## 3. Why Unidirectional `@ManyToOne` Beats `@OneToMany` for Large Collections

Even though `@OneToMany` defaults to `FetchType.LAZY`, keeping a `List<Order>` on `Customer` introduces major performance and memory pitfalls:

1. **All-or-Nothing Memory Loading:** `FetchType.LAZY` only delays loading. Once `customer.getOrders()` is touched, Hibernate runs `SELECT * FROM orders WHERE customer_id = ?` and loads **all** rows into JVM memory at once.
2. **No Collection-Level Pagination:** `customer.getOrders()` is a plain Java getter (`List<Order>`), so you cannot pass `Pageable` or cursor parameters to it. Offset or keyset pagination requires a repository query.
3. **Full Collection Load on Insert:** Calling `customer.getOrders().add(newOrder)` on a lazy Hibernate `PersistentBag` forces Hibernate to fetch the entire existing order history from the database just to append one new row. With unidirectional `@ManyToOne`, inserting an order executes a single `INSERT`:
   ```java
   order.setCustomer(entityManager.getReference(Customer.class, customerId));
   orderRepository.save(order);
   ```
4. **Accidental Serialization & Logging Triggers:** Lombok's `@ToString`, `@EqualsAndHashCode`, or Jackson JSON serialization can accidentally call `getOrders()`, triggering massive queries or `LazyInitializationException`.
5. **Default `EAGER` Trap on `@ManyToOne`:** Remember that `@ManyToOne` defaults to `FetchType.EAGER`, so always explicitly declare `@ManyToOne(fetch = FetchType.LAZY)`.

---

## 4. Practical Decision Rule

* **Use Unidirectional `@ManyToOne(fetch = FetchType.LAZY)` + Repository Queries** when child records can grow large or need pagination/filtering (e.g., `Customer` and `Order`):
  ```java
  // Offset pagination
  Slice<Order> findByCustomerId(Long customerId, Pageable pageable);

  // Cursor / Keyset pagination
  List<Order> findTop20ByCustomerIdAndIdLessThanOrderByIdDesc(Long customerId, Long lastSeenId);
  ```
* **Use Bidirectional `@OneToMany(mappedBy = ..., cascade = CascadeType.ALL, orphanRemoval = true)`** only when the parent acts as a strict **Aggregate Root** managing a small, bounded collection of children that cannot exist independently (e.g., `Order` and `OrderLineItem`).
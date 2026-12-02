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
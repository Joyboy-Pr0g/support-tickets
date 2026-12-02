# Spring Fundamentals

## 1. Inversion of Control (IoC) & The IoC Container

* **The Concept:** Normally, your code is in charge—you write `new MyService()` whenever you need an object. With IoC, you hand that control over to Spring.
* **The Container (`ApplicationContext`):** Think of this as Spring's "magic box" or factory. When your app starts up, the container reads your configuration, creates your objects, wires them together, and holds onto them until your app needs them. *(Note: `BeanFactory` is the older, bare-bones version; `ApplicationContext` is the standard one used in real apps).*

## 2. Spring Beans

* **What they are:** A "Bean" is just a regular Java object (POJO) that lives inside the Spring IoC Container. If you instantiate an object yourself with `new`, it's just a plain Java object. If Spring creates and manages it for you, it's a **Bean**.
* **Bean Scopes:** How long a bean lives and how many copies exist:
  * **Singleton (Default):** Spring creates one shared instance of the bean for the entire application.
  * **Prototype:** Spring creates a brand-new instance every single time you ask for it.
  * *(Web apps also have Request, Session, and Application scopes).*
* **Bean Lifecycle:** Spring manages the full life of a bean—creating it, injecting its dependencies, running any setup code (`@PostConstruct`), letting your app use it, and running cleanup code (`@PreDestroy`) when the app shuts down.

## 3. Dependency Injection (DI)

* **What it is:** The mechanism the IoC container uses to connect beans together. Instead of `OrderService` creating `new PaymentService()`, Spring sees that `OrderService` needs a `PaymentService` and automatically hands it over.
* **The 3 Injection Types:** Constructor injection (best practice), Setter injection, and Field injection (`@Autowired` directly on a variable—convenient, though discouraged in production code because it makes testing harder).

## 4. Configuration Styles (How you tell Spring what to manage)

How does Spring know which classes should become Beans? You configure it using one of three approaches:

* **Annotations & Component Scanning (Modern Standard):** You put annotations like `@Component`, `@Service`, or `@Repository` on your classes. Spring scans your packages (`@ComponentScan`) and automatically turns them into beans.
* **Java Configuration (`@Configuration` & `@Bean`):** You write a dedicated Java class with methods annotated with `@Bean` that explicitly return the objects you want Spring to manage. This is especially useful when configuring third-party libraries where you can't edit the source code to add `@Component`.
* **XML Configuration (Legacy):** Defining beans in an `applicationContext.xml` file. Rarely used in new projects, though still encountered in older enterprise systems.

## 5. Aspect-Oriented Programming (AOP)

* **What it is:** A way to separate "cross-cutting concerns"—code that gets repeated everywhere across your app, like **logging, security checks, or database transactions**—from your actual business logic.
* **How it works:** Instead of copy-pasting `logger.info("Method started")` inside 50 different methods, you write one "Aspect" and tell Spring to automatically wrap it around those methods behind the scenes using proxies.

## 6. Spring Expression Language (SpEL) & Properties

* **Externalized Configuration:** Reading values from `.properties` or `.yml` files (like database URLs or API keys) and injecting them into your beans using `@Value("${my.property}")`.
* **SpEL:** A lightweight expression language (`#{...}`) that lets you evaluate logic or reference other bean properties dynamically inside annotations or configs.
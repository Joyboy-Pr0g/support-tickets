# Support Ticket API

## Stack
- Spring Boot 4, Java 17, Spring Security 7, Hibernate 7, PostgreSQL, Redis, Flyway
- Jackson 3: databind/core classes are `tools.jackson.*`, annotations stay `com.fasterxml.jackson.annotation`
- JJWT is used for JWT (design note in docs/); it brings Jackson 2 transitively — never import `com.fasterxml.jackson.databind` in app code

## Commands
- Run: `.\mvnw.cmd spring-boot:run`
- Dev profile: `SPRING_PROFILES_ACTIVE=dev`

## Layout
- Package by feature: `user/`, `auth/`, `security/`, `common/`
- Each feature: `controller/`, `service/`, `repository/`, `entity/`, `dto/request`, `dto/response`

## Conventions
- No comments in code
- Constructor injection with `@RequiredArgsConstructor`; injected fields must be `final`
- DTOs are records; controllers never return entities
- Services return entities to other services, DTOs only to controllers
- Entities: `@NoArgsConstructor(access = PROTECTED)`, no class-level `@Setter`, named methods for changes
- Errors: `ProblemDetail` via `GlobalExceptionHandler`; only our own exceptions expose `getMessage()` to clients
- Compare `Long`/objects with `.equals` / `Objects.equals`; enums with `==`
- Never add a dependency without asking

## Known traps
- Check the package of every import: name clashes we've hit include `UserPrincipal`,
  `Transactional` (use Spring's), `AuthenticationException`, `DisabledException`,
  `ConstraintViolationException`, Jackson 2 vs 3
- Use the Spring `@Transactional`, never `jakarta.transaction.Transactional`
- Don't call Redis or other external systems inside a DB transaction
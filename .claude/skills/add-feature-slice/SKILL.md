---
description: Creates a new feature slice (entity, migration, repository, service, controller, DTOs, mapper, exception handling) following project conventions. Use when adding a new domain feature such as tickets or comments.
---

# Add a feature slice

1. Write the Flyway migration first (follow the migrations rule)
2. Entity extending BaseEntity, protected no-args constructor, constructor with required fields, named change methods
3. Repository; add query methods only when needed
4. Request/response DTO records with validation annotations
5. Mapper entity -> response DTO
6. Service with @Transactional on writes; throw our own exceptions (ResourceNotFoundException, BusinessRuleException, BadRequestException)
7. Controller: @Valid on bodies, @AuthenticationPrincipal for the current user, 201 + Location on create, 204 on delete
8. Add @PreAuthorize for role checks
9. Run the app and confirm Hibernate validation passes against the migration
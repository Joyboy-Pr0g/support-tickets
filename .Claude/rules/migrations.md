---
paths:
  - "src/main/resources/db/migration/**"
---

# Flyway rules
- File name: `V<n>__<description>.sql` (capital V, two underscores)
- Never edit a migration that has already been applied; add a new version
- Keep the Java enum and SQL CHECK constraints in sync
- Timestamps are TIMESTAMPTZ (entities use Instant)
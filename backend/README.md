# SmartStay API

Spring Boot 4.2 on Java 25 (builds with JDK 25 or newer), PostgreSQL 18, Flyway, Spring Session JDBC.

## Run

```bash
docker compose up -d          # from the repo root: PostgreSQL on 5442, Mailpit on 1025/8025
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

- API: http://localhost:8088 (`GET /api/meta` is public; everything else under `/api` needs a session)
- Swagger UI: http://localhost:8088/swagger-ui.html
- Health: http://localhost:8088/actuator/health
- Mailpit inbox (emails sent in dev): http://localhost:8025

## Test

Tests run against a real PostgreSQL 18 started by Testcontainers, so Docker must be running.

```bash
./mvnw test
./mvnw test -Dtest=SmartStayApplicationTests#metaIsPublic   # one test
```

## Conventions

- Schema changes are Flyway migrations in `src/main/resources/db/migration` (`V<n>__<name>.sql`); Hibernate only validates (`ddl-auto: validate`).
- Errors are RFC 9457 problems with a stable `code` property (`ApiException`, `ApiExceptionHandler`); the frontend maps `code` to EN/FR text.
- Code is organised by module under `ga.lephilo.smartstay` (`common`, `meta`, then `auth`, `access`, `audit`, `rooms`, `guests`, `reservations`, `billing`, `payments`, `messaging`).

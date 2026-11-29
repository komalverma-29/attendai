# AttendAI

AI-powered attendance management platform for schools, colleges, and enterprises.

---

## Quick Start — Fresh Installation

### Prerequisites

- Java 21+
- Maven 3.9+
- MariaDB 10.6+ running and accessible
- An empty `attendai` database (or one created by Flyway on first run)

### 1. Configure the database

Set these environment variables (or override in `application.yml`):

```bash
export DB_URL=jdbc:mariadb://localhost:3306/attendai
export DB_USERNAME=attendai
export DB_PASSWORD=your_db_password
```

### 2. Configure the JWT secret

```bash
export JWT_SECRET=your-minimum-32-character-secret-key-here
```

### 3. Bootstrap the first system administrator

On a **fresh database** (zero users), set these environment variables before starting the application:

```bash
export ATTENDAI_BOOTSTRAP_ENABLED=true
export ATTENDAI_BOOTSTRAP_ADMIN_EMAIL=admin@yourorganisation.com
export ATTENDAI_BOOTSTRAP_ADMIN_PASSWORD=YourStrongPassword1!
export ATTENDAI_BOOTSTRAP_ADMIN_FIRST_NAME=System
export ATTENDAI_BOOTSTRAP_ADMIN_LAST_NAME=Administrator
```

**Security notes:**
- The bootstrap account is created with `mustChangePassword=true`. **Change the password on the first login.**
- After the first successful deployment, set `ATTENDAI_BOOTSTRAP_ENABLED=false` to prevent accidental re-triggering.
- Never commit real credentials to source control.
- The password is BCrypt-hashed by the application — it is never stored in plain text.

### 4. Start the application

```bash
# Core module
mvn spring-boot:run -pl attendai-core

# School module (in a separate terminal, or as a combined deployment)
mvn spring-boot:run -pl attendai-school
```

### 5. First login

```bash
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"admin@yourorganisation.com","password":"YourStrongPassword1!"}'
```

The response will include an `accessToken` and a `refreshToken`. Use `accessToken` as `Bearer <token>` on all subsequent requests.

The `mustChangePassword: true` flag in the user response indicates you must change the password immediately via:

```bash
curl -X POST http://localhost:8080/api/v1/core/users/{userId}/change-password \
  -H "Authorization: Bearer <accessToken>" \
  -H "Content-Type: application/json" \
  -d '{"currentPassword":"YourStrongPassword1!","newPassword":"YourNewStrongPassword2@"}'
```

### 6. Create the first school

The `SYSTEM_ADMIN` role has permissions to create and manage school entities (`SCHOOL_SCHOOL_CREATE`, `SCHOOL_SCHOOL_READ`, `SCHOOL_ADMINISTRATOR_CREATE/READ`).

```bash
curl -X POST http://localhost:8080/api/v1/school/schools \
  -H "Authorization: Bearer <accessToken>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Springfield Academy",
    "code": "SPA",
    "type": "PRIMARY",
    "addressLine1": "123 Main St",
    "city": "Springfield"
  }'
```

### 7. Appoint a school administrator

After creating the school, create a Person and User with the `SCHOOL_ADMIN` role, then register them as a school administrator. Day-to-day school operations (attendance, leave, timetable) are performed by the `SCHOOL_ADMIN`, not `SYSTEM_ADMIN`.

---

## Development Setup

Activate the `dev` profile for a pre-configured local bootstrap:

```bash
mvn spring-boot:run -pl attendai-core -Dspring-boot.run.profiles=dev
```

This uses `application-dev.yml` which pre-enables bootstrap with **dev-only credentials** (`admin@attendai.dev` / `DevAdmin1!`). These credentials are for local development only and must never be used in production.

---

## Bootstrap Idempotency

The bootstrap runner checks `users.count() == 0` before acting. If any user exists, the entire bootstrap block is skipped — even if `ATTENDAI_BOOTSTRAP_ENABLED=true` is still set. This makes it safe to leave the env var set across restarts once the first user has been created.

---

## Architecture

| Module | Purpose |
|--------|---------|
| `attendai-core` | Platform engine: auth, users, persons, roles, permissions, audit, attendance events, notifications |
| `attendai-school` | School domain: schools, teachers, students, sections, timetable, attendance, leave, reports, dashboard |

---

## Running Tests

```bash
# Full test suite
mvn clean test

# Core module only
mvn test -pl attendai-core

# School module only
mvn test -pl attendai-school
```

Expected baseline: **382 core + 555 school = 937 total tests, 0 failures**.

---

## Configuration Reference

| Variable | Default | Description |
|----------|---------|-------------|
| `DB_URL` | `jdbc:mariadb://localhost:3306/attendai` | Database JDBC URL |
| `DB_USERNAME` | `attendai` | Database username |
| `DB_PASSWORD` | `attendai` | Database password |
| `JWT_SECRET` | *(dev default)* | JWT signing secret — **must be overridden in production** |
| `ATTENDAI_BOOTSTRAP_ENABLED` | `false` | Enable first-admin provisioning |
| `ATTENDAI_BOOTSTRAP_ADMIN_EMAIL` | — | Bootstrap admin email address |
| `ATTENDAI_BOOTSTRAP_ADMIN_PASSWORD` | — | Bootstrap admin password (plain; BCrypt-hashed by app) |
| `ATTENDAI_BOOTSTRAP_ADMIN_FIRST_NAME` | `System` | Bootstrap admin first name |
| `ATTENDAI_BOOTSTRAP_ADMIN_LAST_NAME` | `Administrator` | Bootstrap admin last name |
| `ATTENDAI_BOOTSTRAP_ADMIN_USERNAME` | *(derived from email)* | Bootstrap admin username |
| `CORS_ALLOWED_ORIGIN` | `http://localhost:3000` | Allowed CORS origin |
| `FILE_STORAGE_PATH` | `/var/attendai/files` | Local file storage path |

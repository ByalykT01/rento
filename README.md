# Rento

A local demo for short-term rentals, built with Spring Boot, React, and PostgreSQL with PostGIS.

## Run locally

Requires Docker with Compose and Buildx.

```sh
cp -n .env.example .env
docker compose up --build --wait
docker compose exec -T db sh -c 'exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < dev/discovery-listings.sql
```

Open `http://127.0.0.1:8080`. If you already have a `.env`, add any missing demo settings from the template. Set `RENTO_PORT` in `.env` to change the host port. Use `docker compose down` to stop the stack. PostgreSQL data stays in the Compose volume.

## Demo accounts

Docker Compose loads the project-root `.env` into the app. The template enables both demo accounts and lists their credentials. Use plain `KEY=value` lines without shell quoting or `export`. Keep usernames distinct and stable across runs to access existing demo records. Git ignores `.env`.

Anyone can browse listings and request a quote.

- **Owner dashboard** lets owners publish listings, set nightly rates, block dates, and see confirmed bookings under **Manage calendar**.
- **Renter sign-in** lets renters hold quoted dates for 10 minutes and pay with demo funds from the home page. Confirmed stays appear under **Your bookings**.

Use separate browser sessions to try both roles together. Use fictional data for the demo. [Demo privacy notice](web/public/privacy.html)

## Development

For Vite hot reload, run only the database in Docker and start the API and frontend on the host. This requires Java 21+, Maven, and Node.js 22.12+ with npm.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --wait db
mvn -f backend/pom.xml spring-boot:run
```

In another terminal:

```sh
npm ci --prefix web
npm run dev --prefix web
```

Build the frontend with `npm run build --prefix web`.

Use Flyway for schema changes, Spring Data JPA for entity persistence, and Spring Security for authentication and authorization. Keep PostgreSQL-specific queries in SQL.

## Backend tests

Test classes live alongside their feature packages under `backend/src/test/java`. TestNG `@Test(groups = ...)` annotations select these suites.

| Group | Command | Coverage |
| --- | --- | --- |
| `unit` | `mvn -f backend/pom.xml test -Dgroups=unit` | Stay date boundaries, pricing arithmetic, and owner draft validation |
| `integration` | `mvn -f backend/pom.xml test -Dgroups=integration` | Security and sessions, discovery, estimates, publication, owner calendar, quotes, holds, and checkout |
| `regression` | `mvn -f backend/pom.xml test -Dgroups=regression` | Unit and integration cases |
| `smoke` | `mvn -f backend/pom.xml -Psmoke verify -Dgroups=smoke` | Deployed health, frontend delivery, publication, and a confirmed booking over HTTP |

`mvn -f backend/pom.xml test` runs the unit and integration groups. Set `RENTO_TEST_DB_URL` to a disposable PostGIS database to include the `*PostgisTest` classes. Set `DB_USER` and `DB_PASSWORD` if the test database uses credentials other than `rento` and `rento`. These integration tests roll back their test data.

Run the smoke group against a disposable Compose stack using `.env.example` credentials. The smoke tests create listings and a booking. Export `RENTO_PORT` if the stack uses a port other than `8080`. With both the stack running and `RENTO_TEST_DB_URL` set, the following command runs the same full suite as CI.

```sh
mvn -f backend/pom.xml -Psmoke verify
```

## API errors

The API uses RFC 9457 problem details with `application/problem+json`. Use the HTTP status and problem `type` to decide how to respond.

### Price changed

If a nightly rate changes before the renter accepts a quote, the hold request returns `412` with type `https://github.com/ByalykT01/rento#price-changed`. Request a fresh quote and let the renter review the new price.

## Checkout tracing

Tracing is off by default. To enable it in Compose, set `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT=http://jaeger:4318/v1/traces` in `.env` and run `docker compose --profile tracing up --wait`. Complete a demo payment and open Jaeger at `http://127.0.0.1:16686`. Find `booking.confirmation` under service `rento`. The duration includes the wait for the capture worker.

The demo exports timing and lifecycle events. It excludes booking and account identifiers, request data, and payment details. Stop the local Jaeger container after inspection to discard its in-memory traces. For a remote receiver, use HTTPS, restrict access, and set a short retention period. Trace delivery is best effort.

## License

Source code is available under the [MIT License](LICENSE).

The original prose in this README and the demo privacy notice, along with the fictional listing data in `dev/discovery-listings.sql`, are available under CC BY 4.0. Credit Taras Byalyk, link to the license, and indicate any changes when sharing. [Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/)

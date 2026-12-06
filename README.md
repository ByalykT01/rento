# Rento

A local demo for short-term rentals, built with Spring Boot, React, and PostgreSQL with PostGIS.

## Run locally

Requires Java 21+, Maven, Node.js 20.19+ or 22.12+, npm, and Docker Compose.

```sh
cp -n .env.example .env
docker compose up --wait
mvn -f backend/pom.xml spring-boot:run
```

If you already have a `.env`, add any missing settings from `.env.example`.

In another terminal, start the frontend and open the URL printed by Vite.

```sh
npm ci --prefix web
npm run dev --prefix web
```

Once the API is running, load fictional listings for map search.

```sh
docker compose exec -T db psql -v ON_ERROR_STOP=1 -U rento -d rento < dev/discovery-listings.sql
```

## Demo accounts

Spring Boot reads the project-root `.env` at startup. The template enables both demo accounts and lists their credentials. Use plain `KEY=value` lines without shell quoting or `export`. Keep usernames distinct and stable across runs to access existing demo records. Git ignores `.env`.

Anyone can browse listings and request a quote.

- **Owner dashboard** lets owners create listings, set nightly rates, publish listings, and block dates.
- **Renter sign-in** lets renters hold quoted dates for 10 minutes and pay with demo funds from the home page. Confirmed stays appear under **Your bookings**.

Use separate browser sessions to try both roles together. Use fictional data for the demo. [Demo privacy notice](web/public/privacy.html)

## Development

```sh
mvn -f backend/pom.xml test
npm run build --prefix web
```

Set `RENTO_TEST_DB_URL` to a disposable PostGIS database to include the checkout integration test. The API binds to loopback by default. Configure its database connection in `.env` with `DB_URL`, `DB_USER`, and `DB_PASSWORD`. Process environment variables take precedence when set.

Use Flyway for schema changes, Spring Data JPA for entity persistence, and Spring Security for authentication and authorization. Keep PostgreSQL-specific queries in SQL.

## API errors

The API uses RFC 9457 problem details with `application/problem+json`. Use the HTTP status and problem `type` to decide how to respond.

### Price changed

If a nightly rate changes before the renter accepts a quote, the hold request returns `412` with type `https://github.com/ByalykT01/rento#price-changed`. Request a fresh quote and let the renter review the new price.

## License

Source code is available under the [MIT License](LICENSE).

The original prose in this README and the demo privacy notice, along with the fictional listing data in `dev/discovery-listings.sql`, are available under CC BY 4.0. Credit Taras Byalyk, link to the license, and indicate any changes when sharing. [Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/)

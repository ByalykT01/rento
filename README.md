# Rento

A local demo for short-term rentals, built with Spring Boot, React, and PostgreSQL with PostGIS.

## Run locally

Requires Java 21+, Maven, Node.js 20.19+ or 22.12+, npm, and Docker Compose.

```sh
docker compose up --wait
mvn -f backend/pom.xml spring-boot:run
```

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

Anyone can browse listings and request a quote. To enable the owner and renter accounts, set the following variables and restart the API from the same shell. Use distinct fictional usernames and keep them stable across runs to access existing demo records.

```sh
export RENTO_OWNER_USERNAME=local-owner
export RENTO_OWNER_PASSWORD=demo-owner-password
export RENTO_RENTER_USERNAME=local-renter
export RENTO_RENTER_PASSWORD=demo-renter-password
SPRING_PROFILES_ACTIVE=local-owner,local-renter mvn -f backend/pom.xml spring-boot:run
```

- **Owner dashboard** lets owners create listings, set nightly rates, publish listings, and block dates.
- **Renter sign-in** lets renters hold quoted dates for 10 minutes and pay with demo funds from the home page. Confirmed stays appear under **Your bookings**.

Use separate browser sessions to try both roles together. Use fictional data for the demo. [Demo privacy notice](web/public/privacy.html)

## Development

```sh
mvn -f backend/pom.xml test
npm run build --prefix web
```

Set `RENTO_TEST_DB_URL` to a disposable PostGIS database to include the checkout integration test. The API binds to loopback by default. Override the database connection with `DB_URL`, `DB_USER`, and `DB_PASSWORD`.

Use Flyway for schema changes, Spring Data JPA for entity persistence, and Spring Security for authentication and authorization. Keep PostgreSQL-specific queries in SQL.

## License

Source code is available under the [MIT License](LICENSE).

The original prose in this README and the demo privacy notice, along with the fictional listing data in `dev/discovery-listings.sql`, are available under CC BY 4.0. Credit Taras Byalyk, link to the license, and indicate any changes when sharing. [Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/)

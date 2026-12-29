# Rento

Rento is a short-term rental demo built with Spring Boot, React, and PostgreSQL with PostGIS. Owners can list properties, and renters can browse and book stays with demo funds.

## Run locally

Install Docker with Compose and Buildx. From the project root, run the following commands.

```sh
test -f .env || cp .env.example .env
docker compose up --build --wait
```

Open [Rento](http://127.0.0.1:8080). Demo login credentials are in `.env`.

See the [frontend guide and rollout plan](web/README.md) for feature structure and targeted checks.

# Rento

A Spring Boot and React foundation for a property rental marketplace. See [the system design](SYSTEM-DESIGN.md) for the planned architecture and release criteria.

## Run locally

Requires Java 21 or newer, Maven, Node.js 20.19+ or 22.12+, npm and Docker with Compose.

1. Start PostgreSQL with PostGIS using `docker compose up -d`.
2. Start the API using `mvn -f backend/pom.xml spring-boot:run`.
3. In another terminal run `npm install --prefix web` followed by `npm run dev --prefix web`.
4. Open the Vite URL shown in the terminal. The page calls the API and displays the PostGIS version.

The local database credentials are development defaults. Configure `DB_URL`, `DB_USER` and `DB_PASSWORD` for other environments. Database data persists in a Docker volume.

Run `mvn -f backend/pom.xml test` and `npm run build --prefix web` to check the builds. To serve the built frontend from Spring Boot, copy the contents of `web/dist` into `backend/target/classes/static` after building the backend. Production packaging and deployment are future work.

# Rento

A local demo for short-term rentals. Renters can browse a map, message listing owners, book with demo funds, and cancel a stay. Owners can publish listings, reply to renters, and manage rates and availability. Built with Spring Boot, React, and PostgreSQL with PostGIS.

## Run locally

Requires Docker with Compose and Buildx.

```sh
cp -n .env.example .env
docker compose up --build --wait
docker compose exec -T db sh -c 'exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < dev/discovery-listings.sql
```

Open `http://127.0.0.1:8080`. Find the owner and renter credentials in `.env.example` and use separate browser sessions to try both roles. Use `docker compose down` to stop the demo. [Demo privacy notice](web/public/privacy.html)

To try messaging, publish a listing as the owner. Open it in the renter session and select **Contact owner**. Both participants can reopen the conversation from **Messages**.

## Development

Use JDK 25, Maven 3.10.2, and Node.js 22.13+ with npm. With `.env` set up, start PostGIS and the API.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --wait db
mvn -f backend/pom.xml spring-boot:run
```

Start Vite in another terminal.

```sh
npm ci --prefix web
npm run dev --prefix web
```

Set `RENTO_API_ORIGIN` when starting Vite to proxy to a different backend address.

Run the linters with `npm run lint --prefix web` and `mvn -f backend/pom.xml validate`. Run backend tests with `mvn -f backend/pom.xml test`. Set `RENTO_TEST_DB_URL` to include integration tests against disposable PostGIS. [CI workflow](.github/workflows/smoke.yml)

To run the deployed API and browser smoke tests, start a disposable Compose stack and seed it as shown in **Run locally**. Install Chrome or Chromium and run `mvn -f backend/pom.xml -Psmoke verify`. Set `RENTO_PORT` when testing a stack on a different port. Browser checks run headless with Selenide, and the map check observes the browser's GeoJSON response through WebDriver BiDi.

If Chrome or Chromium is installed in a custom location, pass `-Dselenide.browserBinary=/path/to/chromium`. Browser failure screenshots and page source are saved under `backend/target/selenide/`.

For API changes, agree on the domain rule and its examples first. Then update the [OpenAPI contract](docs/rento.openapi.yaml) before changing the HTTP implementation. Run `npm run api:generate --prefix web` and include the generated TypeScript declarations with the change. Frontend API calls go through the shared Axios client in `web/src/api.ts`. Keep booking rules in the application and inventory constraints in PostgreSQL. The container build checks that the declarations match the contract, and the smoke tests validate live responses against it.

## License

Source code is [MIT licensed](LICENSE). The original README and demo privacy notice prose, and the fictional listing data, are [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Credit Taras Byalyk, link to the license, and indicate changes when sharing.

The bundled Warsaw map data is available under the ODbL. [Map data and attribution](web/public/maps/README.md)

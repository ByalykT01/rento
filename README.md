# Rento

A local demo for short-term rentals. Renters can browse a map, message listing owners, book with demo funds, and cancel a stay. Owners can publish listings, reply to renters, and manage rates and availability. Built with Spring Boot, React, and PostgreSQL with PostGIS.

## Run locally

Requires Docker with Compose and Buildx. From the project root, copy the settings once and start the demo.

```sh
cp -n .env.example .env
docker compose up --wait
```

Open `http://127.0.0.1:8080`. The app loads the fictional listings after its database migrations. Edit `.env` to change ports or demo credentials, then run `docker compose up --wait` again. Use the credentials in `.env` and separate browser sessions to try both roles. Run `docker compose up --build --wait` after source changes and `docker compose down` to stop the demo. [Demo privacy notice](web/public/privacy.html)

Compose automatically loads the local [override](compose.override.yaml). Deployments can explicitly select only the [base file](compose.yaml) with `docker compose -f compose.yaml up --wait`. The base file leaves PostgreSQL on the Compose network and skips fictional data. [Compose file merging](https://docs.docker.com/compose/how-tos/multiple-compose-files/merge/)

To try messaging, publish a listing as the owner. Open it in the renter session and select **Contact owner**. Both participants can reopen the conversation from **Messages**. Open conversations receive live updates and catch up from stored history after reconnecting. Use **Mark as read** to clear your unread indicator through the latest displayed message.

Use **City overview** to explore clusters across Warsaw. Search dates to switch to matching rentals and stay totals. Use **Load more** to see additional cards in a dense area.

## Pending-payment monitoring

Set `COMPOSE_PROFILES=monitoring` in `.env` and run `docker compose up --wait`. Open the **Alerts** page at `http://127.0.0.1:9090`. The app serves metrics on an internal management port. The alert fires when the oldest accepted demo payment has waited over 60 seconds. A separate rule flags pending payments with no recorded acceptance time.

On a disposable deployment, set `RENTO_DEMO_CAPTURE_ENABLED=false` in `.env` and run `docker compose up --wait`. Complete demo checkout, then wait for `RentoPaymentConfirmationStalled` to fire while `/api/status` continues to respond. Set the value back to `true` and run the same command. After the booking confirms, Prometheus clears the alert at the next scrape and rule evaluation. For staging notifications, configure Prometheus's `alerting.alertmanagers` target and set the receiver in Alertmanager before running the drill there.

## Development

Use JDK 25, Maven 3.10.2, and Node.js 22.13+ with npm. If the demo is running, stop it with `docker compose down` to free the API port. With `.env` set up, start PostGIS in Docker and run Spring Boot on the host for debugging.

```sh
./dev/backend
```

Start Vite in another terminal.

```sh
npm ci --prefix web
npm run dev --prefix web
```

Spring Boot uses `RENTO_PORT` and `RENTO_DB_PORT` from the root `.env`. If an existing `.env` has an explicit `DB_URL`, update or remove it when changing the database port. Vite proxies to `RENTO_PORT` by default. Change `RENTO_API_ORIGIN` in the same file to point Vite at a different backend. The backend launcher stops with Ctrl+C. Run `docker compose down` when you no longer need PostGIS.

Run the linters with `npm run lint --prefix web` and `mvn -f backend/pom.xml validate`. Run backend tests with `mvn -f backend/pom.xml test`. Set `RENTO_TEST_DB_URL` to include integration tests against disposable PostGIS. [CI workflow](.github/workflows/smoke.yml)

To run the deployed API and browser smoke tests, start a disposable Compose stack as shown in **Run locally** with the demo credentials from `.env.example`. Install Chrome or Chromium and run `mvn -f backend/pom.xml -Psmoke verify`. Export `RENTO_PORT` for Maven if the disposable stack uses a different port. Browser checks run headless with Selenide, and the map check observes the browser's GeoJSON response through WebDriver BiDi.

If Chrome or Chromium is installed in a custom location, pass `-Dselenide.browserBinary=/path/to/chromium`. Browser failure screenshots and page source are saved under `backend/target/selenide/`.

For API changes, agree on the domain rule and its examples first. Then update the [OpenAPI contract](docs/rento.openapi.yaml) before changing the HTTP implementation. Run `npm run api:generate --prefix web` and include the generated TypeScript declarations with the change. Frontend API calls go through the shared Axios client in `web/src/api.ts`. Keep booking rules in the application and inventory constraints in PostgreSQL. The container build checks that the declarations match the contract, and the smoke tests validate live responses against it.

## Private staging

The [operator runbook](ops/STAGING.md) covers individual accounts, WAL archiving, backup scheduling, isolated restore and external alerting.

## License

Source code is [MIT licensed](LICENSE). The original README and demo privacy notice prose, and the fictional listing data, are [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Credit Taras Byalyk, link to the license, and indicate changes when sharing.

The bundled Warsaw map data is available under the ODbL. [Map data and attribution](web/public/maps/README.md)

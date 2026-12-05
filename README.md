# Rento

A Spring Boot and React foundation for a property rental marketplace.

## Development conventions

Use the standard tools for routine work. For new business features, prefer Spring Data JPA with Hibernate for entity persistence, Spring Security for authentication and authorization, and Flyway for schema changes. Keep explicit SQL for queries that rely on PostgreSQL or PostGIS, such as map search. Add a library when it covers a substantial need beyond what the existing stack provides. Keep listing ownership, publication and booking rules in the application.

## Run locally

Requires Java 21 or newer, Maven, Node.js 20.19+ or 22.12+, npm and Docker with Compose.

1. Start PostgreSQL with PostGIS using `docker compose up --wait`. This waits for PostgreSQL to accept TCP connections before you start the API.
2. Start the API using `mvn -f backend/pom.xml spring-boot:run`.
3. In another terminal run `npm ci --prefix web` followed by `npm run dev --prefix web`.
4. Open the Vite URL shown in the terminal. The page calls the API and displays the PostGIS version.

The local database credentials are development defaults. Configure `DB_URL`, `DB_USER` and `DB_PASSWORD` for other environments. Database data persists in a Docker volume.

Run `mvn -f backend/pom.xml test` and `npm run build --prefix web` to check the builds. To serve the built frontend from Spring Boot, copy the contents of `web/dist` into `backend/target/classes/static` after building the backend. Production packaging and deployment are future work.

## Try listing discovery

After the API has started and run its migrations, load the fictional listings into the local database. You can rerun this command safely.

```bash
docker compose exec -T db psql -v ON_ERROR_STOP=1 -U rento -d rento < dev/discovery-listings.sql
curl -f 'http://localhost:8080/api/listings?west=21&south=52.23&east=21.04&north=52.26'
```

This viewport returns the Old Town studio and Riverside apartment. The search includes points on the viewport boundary and returns up to 100 published listings, with a `truncated` flag when more match.

Open the frontend and pan or zoom to search another area. This first map uses a local background with listing pins and requires no basemap credentials.

Select a pin or a listing title to open its shareable details page. Draft and missing listings both show “Rental unavailable”.

## Try owner publication

With the database running, start the API with the local owner profile. Provide a stable owner username and a password of your choice as environment variables.

```bash
export RENTO_OWNER_USERNAME=local-owner
read -rsp 'Local owner password: ' RENTO_OWNER_PASSWORD
export RENTO_OWNER_PASSWORD
SPRING_PROFILES_ACTIVE=local-owner mvn -f backend/pom.xml spring-boot:run
```

Open **Owner dashboard** in the frontend and sign in. Save a draft and add an approximate public longitude and latitude. To see the listing in the initial Warsaw viewport, try longitude `21.01` and latitude `52.24`. Publish it to make it visible in discovery and at its public URL. Unpublish it to return it to a private draft.

The API binds to loopback by default. Keep the same username across runs to access listings created under that account.

## Try renter sign-in

Start the API with a fictional renter account, then open the home page and select **Sign in as a renter**.

```bash
export RENTO_RENTER_USERNAME=local-renter
read -rsp 'Local renter password: ' RENTO_RENTER_PASSWORD
export RENTO_RENTER_PASSWORD
SPRING_PROFILES_ACTIVE=local-renter mvn -f backend/pom.xml spring-boot:run
```

The home page shows the signed-in username and a sign-out link. To try both roles together, set both pairs of credentials with distinct usernames and use `SPRING_PROFILES_ACTIVE=local-owner,local-renter`. Separate browser sessions let you switch between the owner and renter views without signing out.

## Try calendar blocks and date search

1. Publish a listing inside the initial Warsaw viewport. Select **Manage calendar**, enter a Friday check-in and Sunday checkout, and select **Block dates**.
2. Open **Browse rentals** in a separate browser session and search the same dates. The blocked listing disappears from the map and results. Search again with a Sunday check-in and Monday checkout to see it return. The checkout date is available for the next stay.
3. Remove the block in the owner dashboard and run the original search again. **Clear dates** returns to browsing all published listings in the viewport.

The viewport API accepts optional `checkIn` and `checkOut` query parameters in `YYYY-MM-DD` format. Supply both dates together. PostgreSQL applies calendar availability before the result limit.

## Try a stay estimate

Set a nightly rate in PLN when editing an owner draft and publish the listing. Search for dates and open the listing from its map pin or search result to see the estimate. You can also choose dates directly on a listing page. The seeded Old Town studio costs PLN 250 per night, so a Friday check-in and Sunday checkout total PLN 500 if both nights are available. Blocking either night makes the estimate unavailable.

Select **Get a price quote** to record the current price for those dates. The quote expires after 15 minutes. Owners can still change rates or block dates while a quote is active.

The quote API accepts `POST /api/listings/{id}/stay-quotes` with `checkIn` and `checkOut` in a JSON body. Read the stored price from the response's `Location` URL while the quote is active. The URL returns `404` after expiry.

## Try a reservation hold

Sign in as a local renter, open a listing with a nightly rate, and request a quote. Select **Hold dates for 10 minutes** to accept the quoted total. The home page lists your active holds and their deadlines. The hold survives signing out. During the hold, other renters and owners cannot claim overlapping nights. A stay starting on the checkout date can still go ahead.

If the price changes before acceptance, review the new quote and select the hold button again. Expired holds release the dates automatically.

The API accepts `PUT /api/renter/holds/{quoteId}` with the renter session cookie and the CSRF header returned by `GET /api/renter/session`. Retrying an accepted quote returns the same active hold and deadline. `GET /api/renter/holds` lists the current renter’s active holds.

## Try a demo payment

From **Your active holds** on the home page, select **Pay with demo funds**. The app keeps the agreed price and protects the dates while a local worker captures the simulated payment. **Your bookings** shows the confirmation. To exercise a failure, select **Simulate decline** and retry before the original hold expires. The demo collects no card details and moves no money.

The renter API accepts `PUT /api/renter/bookings/{quoteId}` with the session CSRF header and JSON `{"outcome":"APPROVE"}` or `{"outcome":"DECLINE"}`. Repeating an approved payment returns the existing booking. Read its status in `GET /api/renter/bookings`.

For the checkout regression test, point `RENTO_TEST_DB_URL` at a disposable PostGIS database and run `mvn -f backend/pom.xml test`. The test exercises capture, expiry cleanup and repeated payment requests.

## Demo privacy

Run the demo locally with fictional credentials, listings, locations, and calendar blocks. The app links to its [demo privacy notice](web/public/privacy.html). The owner and renter accounts are configured locally and held in memory. PostgreSQL retains listing and calendar records across restarts. On a disposable demo database, `docker compose down --volumes` removes all stored listings, calendar blocks, and quotes.

Before processing real user data, identify the controller and privacy contact, document each purpose and lawful basis, set retention periods for live data, logs and backups, and identify recipients and any international transfers. Use those details to publish the privacy notice and establish procedures for rights requests, security incidents, and any processor agreements required for the deployment. [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj) · [EDPB guidance on individual rights](https://www.edpb.europa.eu/sme/be-compliant/respect-individuals-rights_en)

## License

Rento’s source code is available under the [MIT License](LICENSE).

The project-authored prose in this README and the demo privacy notice, and the fictional listing data in [`dev/discovery-listings.sql`](dev/discovery-listings.sql), are available under CC BY 4.0. Credit Taras Byalyk, link to the license, and indicate any changes when sharing the material. [Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/)

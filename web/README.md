# Frontend development

Rento uses React, TypeScript, Mantine, TanStack Router and TanStack Query.
The [OpenAPI contract](../docs/rento.openapi.yaml) defines the HTTP operations
and data formats shared with the backend.

## Working on a feature

Start in `src/features`. The messaging entry
points are `MessagesPage` for the lazy route and `ContactOwner` for listing details.
Import each directly so the listing page does not load the inbox.
The route owns the selected conversation in the URL. A reload, a shared link and browser navigation must agree.

- Keep UI, local styles, behavior and tests together by feature. Keep state near
  its owner. Drafts live in memory per conversation until the account changes
  or the inbox closes. Query manages server data. The shell replaces the
  entire workspace cache on identity changes.
  Never persist private messages or credentials in browser storage.
- Share HTTP transport and generated contracts through `src/api.ts` and
  `src/api.generated.d.ts`. For a wire change, edit OpenAPI first and run
  `npm run api:generate`. Keep retry policy and user-facing errors in the feature.
- Other features may use the entry points. Keep query keys and effects internal.
  Move code to shared UI or infrastructure when a second feature needs the
  same behavior. Keep the existing root files until their feature moves.
- Use the existing Mantine theme, shell colors and keyboard focus treatment.
  Design for narrow screens, long translated text, empty data, slow responses,
  session changes and recovery from failures. Keep action labels accessible.
- Test behavior at the smallest useful level. Use Vitest for rules, Testing
  Library with real providers for interactions, and Selenide for browser,
  server and cross-tab behavior. Put DOM selectors in the Java page object.

## Mantine styles

`src/mantine.css` loads the shared core styles before the shell. When adding
a component or upgrading Mantine, check its [CSS dependencies and import
order](https://mantine.dev/styles/css-files-list/). Keep globals first and
base components before their dependents. For example, `Button` needs
`UnstyledButton`. Keep the dates stylesheet with `StayDateInput` so routes
without a calendar can skip it.

Vite bundles the local imports at build time and [loads route CSS with the
corresponding JavaScript](https://vite.dev/guide/features.html#css-code-splitting).
Check the production build with a fresh page load. Open affected dialogs,
popovers and calendars and check keyboard focus as well as the initial view.

## Rollout

| Step | Scope | Behavior to protect before moving on |
| --- | --- | --- |
| 1. Messaging | Inbox, live history, composer, listing contact | Paging during reconnect, retry identity, unread state, session isolation and mobile back navigation |
| 2. Owner | Listing editor, publication, photos and availability | Draft validation, upload recovery, publication rules, protected dates and ownership |
| 3. Discovery | Search URL, viewport, map and results | Stale replies, map/list agreement, deep links, keyboard results and small screens |
| 4. Listing and quote | Gallery, dates, estimate and quote | Date boundaries, quote expiry, sign-in return and preserving search state |
| 5. Booking and trips | Holds, checkout, recovery and cancellation | Idempotent retries, expiry, provider return, private location and receipt visibility |

Treat each row as an independently releasable change. Characterize existing
behavior first, migrate one route or workflow at a time, then delete displaced
code. Reassess common UI and testing helpers after each step. Introduce a new
state library, transport or backend endpoint only for a documented need.

## Owner workspace

`OwnerDashboard` owns the portfolio filters and active editor. A listing row
opens photos, availability or nightly rates on demand. Keep private details and writes inside
the signed-in workspace. The server checks ownership on each operation.

- Publication has two states. Unpublishing returns a listing to draft.
  Saving and publishing are separate actions. Only a public pin is required
  for publication once the draft exists.
- Send the revision the owner reviewed as `expectedRevision` when editing
  or changing publication. Rate edits and photo changes also advance it.
  Keep the original revision while the editor is open. If a refresh or a
  `listing-changed` conflict reveals newer data, offer comparison and require
  an explicit save after review. Treat the address and pin as one edit.
  Deploy the API and web build together with migration V32. Older tabs must
  reload before editing or publishing because the API requires the revision.
- The server derives an approximate public pin from an exact one. Never
  populate public fields with private coordinates. An empty private location
  object clears the saved address. Omitting it preserves the address.
- Keep the same upload ID when retrying the selected file. Published photos
  are read-only. Wait for photo writes to settle before changing publication.
- **Manage rates** overrides the base nightly price for a range of dates.
  The first night is included and the end date is excluded. Adjacent ranges
  are allowed. A base price is required, even when an override covers the
  whole stay. Changes to a published listing apply immediately.
- Keep the rate editor on its original revision. If another tab changes
  the listing, preserve the inputs for comparison and require a fresh edit.
  Refresh the schedule and public search after a write, including a lost
  response. See [agreed stay price](../docs/adr/0001-agreed-stay-price.md)
  for the rollout order and how held terms survive later changes.
- Calendar ranges include the first night and exclude checkout. Only manual
  blocks can be removed. The server makes the final conflict decision because
  holds and concurrent changes may be absent from the displayed calendar.
- `/owner?month=YYYY-MM` reads the whole portfolio in one request. A confirmed
  departure on day one remains visible. Holds and pending payment captures
  appear as temporary unavailability with no renter information. Refresh the
  active month every 30 seconds and after block changes or conflicts. Test
  month navigation and reload with `PortfolioCalendarSmokeIT`.

## Discovery

The route validates shared filters and map bounds independently. Keep form
edits local until submission, even when the map moves. The search key and
cursor cover the applied dates, capacity, budget, bounds and zoom. Each page
uses the query cancellation signal. The first page supplies the map features
and total. Subsequent pages append rentals. Retry a failed page with its
original cursor and start at page one after any criteria change.

- `minGuests` filters by declared capacity. Unknown capacity remains visible
  until a minimum is set. Capacity is advisory and does not change the quote
  or hold.
- `maxTotalGrosz` is an inclusive limit on the estimated price for all nights.
  Convert PLN text to integer grosz without floating-point multiplication.
  Clearing dates removes the budget and keeps the applied capacity and area.
- A card uses the first active photo by upload order. Search returns metadata
  only. Load the public thumbnail lazily and keep the link usable on failure.
  V33 stores a preview with a 256 px long edge on new large uploads. Small
  and older photos reuse the processed JPEG. Removal clears both images.
- City overview tiles contain unfiltered counts. Hide that mode whenever
  capacity or dates are applied. Keep the list available if the map fails.

The mobile list loads MapLibre on demand. Keep map imports inside the lazy
map module and use the shared stay date input for accessible calendar controls.

## Listing and trips

The listing route carries the applied filters and validated map area from discovery.
The sign-in return is a one-time navigation hint that expires after 15 minutes.
Keep filters and area together when returning to search. The listing
and discovery forms share the Warsaw date rules in `src/stayDates.ts`.

The trips route reconciles holds and bookings by quote ID after checkout.
Wait for both reads on entry before offering payment. A failed refresh can
leave earlier data in the query cache, including during automatic retries.
The provider return selects a hold for the same renter. Read payment status
from the server before offering another payment. Past bookings retain their
summary. Only current and upcoming confirmed stays can reveal the address.

## Verification

From `web/`, use `npm ci` and `npm run dev` with the local backend. Run
`npm test -- src/features/messaging` or target a file and test name with
`npm test -- MessagesPage.test.tsx -t 'switching conversations'`.
Use `npm run typecheck` and `npm run lint` for cross-file changes.
Run `npm run build` for a deployable frontend. The Docker build runs frontend
tests alongside its other checks. For live messaging changes also run
`MessagingBrowserSmokeIT` against the rebuilt deployment.
For discovery run `npm test -- src/features/discovery` and
`BrowserDiscoverySmokeIT` against the rebuilt deployment. The browser tests
expect the [sample listings](../dev/fixtures/afterMigrate__discovery_listings.sql)
that local Compose loads through Flyway. When starting the backend directly
from the repository root with a disposable test database, include
`--spring.flyway.locations=classpath:db/migration,filesystem:dev/fixtures`.
For owner changes run `npm test -- src/features/owner` and use
`OwnerDraftSmokeIT` for conflicting edits across tabs or
`OwnerPhotosSmokeIT` for the live photo and publication flow.
For listing and checkout changes run `npm test -- src/features/listing src/features/trips`
and use `ReservationBrowserSmokeIT` for the live sign-in, quote and booking flows.

Check a production build at 360, 390, 768 and 1440 CSS pixels. Include
keyboard-only navigation, a long title, unbroken text and at least one failure
path. For route changes, compare compressed JavaScript on a fresh page load
with the previous build. Keep the map bundle off routes that do not use it.

Messages use a 50-row history page. The first request loads the newest page.
Older reads prepend earlier rows. Stream events carry no message text and only
prompt a fetch after the newest known sequence. A reconnect always catches up,
even if no event arrived. A failed send keeps its identifier for an unchanged
retry. Acknowledgements advance only through the last loaded sequence.

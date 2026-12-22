# Private staging

## Start the candidate

Use a private HTTPS entry point with access controls for testers. Keep the application and management bindings on loopback. Forward the public-facing routes only within the authorized cohort. Expose the management route separately to the monitoring host through a protected network.

Set the deployment values in the root `.env`. Remove the four local owner and renter credential settings and the local profiles. Provide `DB_USER` and `DB_PASSWORD`. Set `RENTO_STAGING_ACCOUNTS_FILE` and `RENTO_PGBACKREST_CONFIG` to absolute paths on the host. Store these files outside the checkout. The roster must be readable by the app container UID 10001, and the backup config by the database's `postgres` user. Grant that access using file ownership or an ACL.

Each roster line contains one role, principal and encoded password, separated by whitespace. Roles are `OWNER` and `RENTER`. Use stable lowercase usernames and provision each tester separately. Use `htpasswd -nB -C 12 <username>` to generate a bcrypt hash interactively. Copy the hash after the colon and prefix it with `{bcrypt}` in the roster. Distribute credentials privately. Keep the account mapping in the recovery materials so a restore never reassigns old bookings to another person.

Start the database first and initialize the backup stanza.

```sh
./ops/staging up --build --wait db
./ops/staging exec -T --user postgres db pgbackrest --stanza=rento stanza-create
./ops/backup
./ops/staging up --build --wait
```

The staging launcher selects the base Compose file and staging settings. It defaults to a separate project called `rento-staging` with its own database volume. The staging app enables secure session cookies and needs HTTPS for browser login. It uses simulated payments. See the [Compose file](../compose.staging.yaml).

## Archive and restore

Start from [the pgBackRest configuration example](pgbackrest-s3.conf.example). Set `pg1-user` to the staging database bootstrap role used for backup. Use an encrypted off-host repository with a per-environment path and retain the cipher key separately from the recovered host. The five-minute WAL segment switch leaves time for archiving retries within the 15-minute recovery objective. Independently monitor archive lag and failures. Run `./ops/backup` daily from an operator scheduler, and route nonzero exit results to the responder. The script runs an archive check before taking a full backup. Run `pgbackrest --stanza=rento check` from the database container more frequently to verify delivery. An archive check failure or lag near 15 minutes calls for immediate investigation. [pgBackRest user guide](https://pgbackrest.org/user-guide.html)

Record the primary image and extension versions, WAL coverage, Flyway version, backup identifier and newest acknowledged test write. For the drill, fence the original writer, prepare an empty volume on a fresh isolated database host and configure read access to the repository. Use the same database image as the source. Keep the recovered instance isolated from customers and its archive destination disabled.

Run `pgbackrest --stanza=rento --archive-mode=off restore` as `postgres` with that empty volume attached at `pg1-path`. For recovery to a specific UTC timestamp use `--type=time --target='<timestamp>' --target-action=promote`. Start PostgreSQL on the restored volume without the staging writer's `archive_mode=on` command line. Confirm WAL replay has ended. Before starting the app, run [calendar-audit.sql](calendar-audit.sql) against the restored instance and require zero returned rows. Complete the provider reconciliation described below before enabling payment workers or accepting paid checkout.

Read the known message as its participant. Verify the restored confirmed stay still rejects an overlapping hold and permits an adjacent stay. Verify that pending payment still blocks its dates, enable capture and retry until it confirms once. Measure time through the last application check and compare recovered acknowledgments with the external record. Keep the recovered writer isolated until both checks and the operational review pass. [PostgreSQL recovery](https://www.postgresql.org/docs/17/continuous-archiving.html)

## Alerts from another host

Configure a separate monitoring host with the external Prometheus [configuration](../monitoring/external-prometheus.yaml.example), [Blackbox Exporter module](../monitoring/blackbox.yaml) and [Alertmanager receiver example](../monitoring/alertmanager.yaml.example). Copy both referenced rule files with the Prometheus config. Replace the targets with private HTTPS routes that the monitoring host can reach. Provide a real responder's webhook as a secret file. Use the existing management metrics route through a protected HTTPS proxy and probe the tester-facing `/api/status` externally.

Run `promtool test rules monitoring/alert-tests.yaml` after rule changes. On staging, prove that a worker pause, loss of the scrape, and a host outage each deliver an alert. Re-enable the worker and confirm that the pending booking finishes and the alert resolves. Record receiver and UTC times in the release evidence. [Prometheus alerting](https://prometheus.io/docs/alerting/latest/overview/)

## Refund reconciliation

Keep provider cancellation disabled until dedicated sandbox capture and refund verification passes. Enable new cancellations with `RENTO_PROVIDER_CANCELLATION_ENABLED=true`. Disabling this flag preserves outstanding refund processing.

After a restore, keep the payment worker and paid checkout unavailable until reconciliation is complete. Compare provider order and refund history for every affected account across the recovery window, including bookings that are locally confirmed and have no refund row. Match original order, booking reference, amount, status and refund reference against the restored records. Resolve discrepancies using provider evidence and recover the missing booking/cancellation history before permitting the worker or checkout to operate. Require a clean calendar and refund audit after reconciliation. Local audits alone cannot detect external effects missing from a restored backup.

Run `ops/refund-audit.sql` alongside the calendar audit. For a refund in review, retrieve the original order and refund history in the matching provider account. Record the order, external refund reference, amount, status and the evidence location in the incident record. To resume retrieval, run `ops/refund-resume.sql` through psql with variables `booking_id`, `operator_name`, `evidence` and `action`. Choose `-v action=retrieve` for uncertain or observed submissions. This preserves or establishes the submission marker and renews the reconciliation deadline. If the record has neither a submission marker nor a provider refund ID, and provider history confirms the refund was never accepted, specify `-v action=submit_unsent` to allow its first submission. The script refuses that action when a submission or provider identity has been recorded. Both actions record the operator, evidence and previous review reason. Older recovery actions may have set submission markers without a provider request. Treat those markers as uncertain until the original provider evidence and audit history have been reconciled. If an uncertain submission has no visible refund, retain the obligation and escalate with the provider before any further external write. When the provider confirms a settlement rejection, the worker can retry after a delay with the same refund parameters. Reconciliation escalates after 20 consecutive failed checks or the configured deadline (24 hours by default).

For a captured order whose booking cannot be fulfilled, the worker verifies the original account, order, booking reference, currency and full amount before recording a failed booking and refund obligation together. The compensation policy covers premature capture, missing protected inventory and a late capture on a failed booking. If an earlier payment operation remains in review or a failed booking has a capture without a recorded refund obligation, inspect the original order and run `ops/payment-exception-reconcile.sql` with `booking_id`, `operator_name` and `evidence`. The operation retrieves provider evidence and cannot initiate capture or void. Existing refund obligations use the refund recovery procedure above.

When upgrading from a version before V31, reconcile historical failed provider bookings against the original provider orders. Historical payment events lack capture hints until their authenticated COMPLETED notifications are redelivered. For a reviewed creation with no stored order ID, the operator script requires exactly one distinct authenticated order reference for the booking and provider account. Conflicting or missing references require investigation with the provider. The worker checks the reference again before recording compensation.

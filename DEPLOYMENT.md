# Deployment boundaries and staging

The owner authorized using the 403 VPS for builds/checks and backend development.
No instruction has authorized live installation, DNS, publication, firewall changes
or edits to existing services. All work so far is in
`/home/PwrUser/luls-mileage-dev` with project-owned transient build/test processes.
Do not restart or repurpose the 403 services, websites or retired EO infrastructure.

The browser can be served by the public-site VPS while the API/database run on
the 403 backend VPS. Proposed hostnames are examples, not configured DNS records.
Serve a frontend-origin `/api` proxy to the backend over an authenticated private
path or verified HTTPS; Android may use the backend's HTTPS hostname. No database
port should be exposed publicly. Confirm available resources and reserve capacity
for existing services before staging installation.

## Reviewable staging package

`infra/compose.staging.yml`, `backend/Dockerfile`, `.env.example` and
`infra/nginx.staging.conf.example` are templates, not installed configuration.
Choose real hostnames, bind addresses, certificates and private secret files.
Replace example values; generate independent random session/bootstrap/database
secrets. Resolve container image tags to trusted immutable digests before release.
No secret from an existing unrelated service may be reused.

After explicit deployment approval, on an isolated staging instance:

```bash
docker compose --env-file .env -f infra/compose.staging.yml build
docker compose --env-file .env -f infra/compose.staging.yml up -d db
docker compose --env-file .env -f infra/compose.staging.yml run --rm api alembic upgrade head
docker compose --env-file .env -f infra/compose.staging.yml up -d api
```

The API binds host loopback port 8765. Confirm the port is free first. Verify
health/readiness through the intended proxy, owner bootstrap, manager invitation,
owner-only trips, submitted-only manager reports, device revocation and exports.
Serve `web/dist` over HTTPS with the example security headers. Test Safari cookie
behavior and the PWA update path. Do not change an existing site's server block
without reviewing an exact proposed diff and rollback.

## Backup and restore

Before launch install version-compatible `pg_dump`/`pg_restore` and age, select a
private backup destination and an owner-controlled age recipient. Keep the private
age key off the application host where practical. `scripts/backup.sh` produces an
encrypted custom-format dump plus checksum with private permissions. Schedule only
after authorization; no cron entry has been installed. Proposed retention is 30
days, subject to the owner's policy and deletion commitments.

Restore using `scripts/restore.sh` into a **new empty database**, not the active
one. Verify schema revision, record/report counts, authorization, route identities,
report totals and application flows. Exercise restoring an encrypted backup with
the actual key and installed tooling before declaring backups tested. Test PostgreSQL
dump/restore independently in the disposable cluster. The synthetic encrypted age
backup/restore drill passed on December 12: migration schema, owner login and report
totals were verified after restoration. The ephemeral test key was removed.
Operational owner-key provisioning, scheduled backups and a real-key restore drill
remain separate launch requirements.

## Rollback

Retain the previous frontend artifact and API image, database dump, schema revision
and proxy configuration before each approved release. A frontend rollback swaps
the static directory and explicitly bumps the service-worker cache version. An API
rollback must remain compatible with the migrated schema; prefer forward fixes for
data migrations. Never apply an untested destructive downgrade to real location
history. Recover to a new verified database and change the app connection only
after owner approval. No rollback modifies unrelated sites or credentials.

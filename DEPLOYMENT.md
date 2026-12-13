# Live pilot deployment

The owner explicitly requested live user and company dashboards on December 12,
2026. The dashboard is at https://luls.lol/mileage/ and the Android API is
https://luls.lol/mileage/api/v1. The public-site host serves the web build and
proxies the Mileage API over verified HTTPS to the 403 VPS. No DNS or firewall
change was needed. Only Mileage-specific nginx includes were added; existing
routes and network guards were preserved. Configuration backups precede each
validated nginx reload.

On the 403 VPS, `/home/PwrUser/luls-mileage-live` contains an independent runtime
virtual environment, versioned backend release, private configuration and PostgreSQL
data. `luls-mileage-db.service` and `luls-mileage-api.service` are the new project
services. PostgreSQL accepts only a private Unix socket, with peer authentication
and a separate application role. The API binds loopback port 8767. Production
settings enforce PostgreSQL, HTTPS origins and secure cookies. Cookie scope is
`/mileage/api/v1`. Sessions and passwords do not appear in access logs.

The owner supplied the two live account credentials separately. They were passed
to the provisioner through stdin and saved only as Argon2 password hashes in the
live database. Neither usernames nor passwords belong in source, examples, the
APK, screenshots committed to Git, release notes or this document. Owner and
company HTTPS login, cookie path, logout and company denial of private trip access
were verified. Public owner registration remains disabled after provisioning.

`infra/nginx.live-backend.conf` and `infra/nginx.live-public.conf` reproduce the
Mileage routes. `scripts/install-live-route.py` backs up, validates and reloads
those includes. `scripts/deploy-live-vps.py` prepares only the dedicated Mileage
runtime; `scripts/provision-live-accounts.py` refuses to overwrite existing accounts.
Review these scripts before any future deployment. The live pilot is not evidence
of field accuracy, battery performance or completed production hardening.

Nightly backup setup was rejected by automatic approval review because it had
not been explicitly requested. No operational recovery key, backup service or
backup timer was created. The synthetic encrypted backup/restore drill passed;
owner-key provisioning and scheduled live backups remain open.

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

## Database IPC isolation

The live Mileage database has its own IPC namespace and a private 64 MiB tmpfs
at `/dev/shm`. See `infra/luls-mileage-db-private-ipc.conf`; these settings are
also included in the bootstrap database service definition. This prevents login
session IPC cleanup for the regular runtime user from removing PostgreSQL shared
memory. System-wide login policy and unrelated services remain unchanged.

A December 12 sync HTTP 500 was caused by a missing PostgreSQL shared-memory
segment. The service-only isolation was installed, the private database/API were
restarted, and the public readiness endpoint again returned ready. Existing
accounts and stored data were retained; no APK replacement is needed for this fix.
References: [PostgreSQL IPC cleanup](https://www.postgresql.org/docs/16/kernel-resources.html#SYSTEMD-REMOVEIPC)
and [systemd service isolation](https://www.freedesktop.org/software/systemd/man/latest/systemd.exec.html).

## Company business-drive visibility (0.1.3)

The company dashboard reads a dedicated owner-scoped projection of current active
business trips. Sync commits automatically make these rows visible; no report
submission is required. Only business-report fields are selected from JSON; notes
and raw/planned route geometry are excluded from the projection. Reclassifying
a trip Personal or deleting it removes it from the current company list on sync.
Previously submitted formal reports retain their historical snapshots.

GPS reverse lookup is an owner-authenticated endpoint and uses the existing
Photon provider, cache and rate gate. The live pilot owner explicitly approved
automatic endpoint lookup in chat. Android enables it after live account sign-in
and preserves explicit Settings opt-outs. Custom servers require the in-app
coordinate/provider-sharing choice. Full routes and private notes are not sent
to the address provider.

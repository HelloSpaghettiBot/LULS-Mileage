# Architecture and decisions

The owner selected a two-account instance: one recording/mileage owner and one
manager. Database uniqueness constrains both roles. Invitations bind the manager
to the owner, and deleting the owner invalidates the linked manager and sessions.
There is no team signup, fleet or manager access to unsubmitted trip data.

Android is authoritative for unsynced GPS and active-session state. A pure Kotlin
engine returns immutable snapshots and quality flags. SQLiteOpenHelper commits
raw observations and snapshots together, with WAL and FULL synchronous mode.
It is a deliberate first-iteration alternative to Room: the atomic SQL path is
small and independently inspectable; Room/schema tooling remains a future choice.
Compose supplies the native UI. Google Fused Location has an Android platform
fallback. Activity transitions exclude walking/cycling when current; passenger
and public-transport identification cannot be guaranteed. No proprietary algorithm
is claimed. No network or map provider is needed for recording.

The browser is React/TypeScript with a Dexie database per account and a separate
guest database. It caches only authorized data fetched in that account context.
The service worker caches public shell/assets, never API responses. The outbox
freezes attempted operations before transmission; new edits cannot alter a request
that may already have committed. Conflicts require explicit resolution.

PostgreSQL is the staging/sync source of truth. SQLite is the development and
lightweight test adapter. SQLAlchemy models cover accounts, sessions, invitations,
devices, versioned records, raw route points, changes, immutable operation results,
report snapshots and audit actions. This preview stores validated entity payloads
as JSON inside ownership/revision rows. Full normalized expense, schedule-exception,
organization and report-membership tables are not implemented yet.

FastAPI validates contracts and ownership. Argon2id hashes passwords. Browser
sessions use HttpOnly/SameSite cookies with explicit CSRF and Origin checks.
Native opaque device tokens are revocable and stored with Android Keystore.
Report snapshots include explicitly selected business fields, not routes or private
notes. Approval changes report status and audit history, never the snapshot.

All distances use meters. GPS accumulation retains double precision in active
state; trip metadata serializes to six decimal places. Financial calculations use
exact decimals / integer fractions, per-trip half-up rounding to minor currency
units, followed by addition. Employer reimbursement is distinct from tax estimates.
Custom rates are preserved on trips. No future-year official rate is assumed.

No map tiles/geocoder are active. Android provides a local route-line preview;
browser geographic maps and provider selection remain planned. Public OSM tiles
are not an unlimited offline tile service. Provider terms must be reviewed before
activation. The low-level tracker continues without any provider.

Build/test work runs on the authorized 403 VPS in its own user directory and
bounded transient scopes. Staging manifests do not grant permission to change
production. The public-site VPS and backend VPS can remain separate, with a
same-origin browser API proxy over an authenticated private/HTTPS backend path.

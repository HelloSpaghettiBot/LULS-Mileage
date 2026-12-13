# Privacy notice — development preview

LULS Mileage is for a consenting mileage user and one invited manager. It has no
advertising SDK, paid analytics, covert recorder activation or location resale.
Automatic recording is an Android capability enabled visibly by the user.

Android stores location observations, accuracy/speed/quality metadata, trips,
vehicles, edits and active-session checkpoints in private application storage.
Recording does not need an account, internet or map provider. Pause stops location
requests and observation storage. OS permissions and force-stop can prevent coverage.
Raw routes may reveal sensitive places; keep the device secure.

Connecting an account is optional. Android offers existing-history upload or
future-only upload; explicit Sync now sends selected trip history and associated
routes to the configured server. The browser stores a separate IndexedDB cache and
durable outbox for each account. Guest records stay separate and are not silently
uploaded at sign-in. Sign-out clears the account cache after explicit handling of
unsynced edits. Browser storage can be evicted; exports and server sync are needed
for reliable backup. Local guest records are visible to other users of that browser
profile; use a private device/profile and export/delete as appropriate.

The server can read uploaded records. HTTPS protects transport; this is not
end-to-end encryption. The Android sync token is encrypted using a Keystore key.
The mileage database currently relies on Android private storage and the device's
OS encryption. Independent application-level database/backup encryption remains
unimplemented; exported CSV/JSON files are plaintext and must be protected by the
user. Database administrators must encrypt server volumes and backup media.

The manager cannot read personal/unclassified trip records, raw points, private
notes, devices or draft reports through the API. Synced business drives appear
automatically for the linked manager, including date/endpoints/purpose, vehicle
identifier, mileage, rates and expenses. Later synced edits update this view;
reclassifying a drive as personal or deleting it removes it from the current view.
The user can also explicitly submit a formal report snapshot. Submitted
snapshots remain readable by the linked manager until owner-account deletion.
Creating a replacement report does not retract an earlier approved report.

Opening a map loads visible tiles from OpenStreetMap; the tile provider receives
your IP address and the viewed map area. Place search sends entered text through
the Mileage API to Photon/komoot. Route calculation sends selected coordinates
to OSRM/FOSSGIS. These services may log requests.

The live pilot owner explicitly approved automatic GPS endpoint address lookup.
After live account sign-in, completed-drive start/end coordinates are sent through
the Mileage API to Photon/komoot to fill empty departure/destination labels.
The provider may log these coordinates; full routes and private notes are not
sent to the address provider. Turn automatic place names off in Android Settings;
an explicit opt-out is preserved. Custom server connections require the in-app
provider-sharing choice. Lookups require connectivity and an authenticated owner
account. Manual labels, recording and local mileage calculations work offline.
Map tiles load only for the visible area, without background tile downloads.
No crash telemetry provider is active.

Server account deletion revokes sessions and cascades owned records, routes,
reports and linked manager access. Independent Android history is retained.
Development instances have no scheduled backups. Proposed encrypted backup
retention is 30 days and must be installed, verified and documented before launch;
it is not an active guarantee. Soft-deleted records and operation/tombstone logs
are retained until account deletion in this preview. Retention automation and
per-record permanent deletion/restore controls remain release requirements.

Use account export and local exports to obtain available data. Exports may contain
sensitive endpoints; share deliberately. No remote wipe of independent Android
history occurs. A future local delete/restore flow must explicitly handle active
recording and unsynced data before a production release.

**Data request contact: OWNER MUST SUPPLY BEFORE PUBLIC LAUNCH.** Hosting operator,
jurisdiction, actual backup policy and terms must be finalized before accepting
real public users. See SECURITY.md and IMPLEMENTATION_STATUS.md.

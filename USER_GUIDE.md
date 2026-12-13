# User guide — preview

## Mileage user on Android

Install the debug APK only as a test build after checking its checksum. Android
may request approval for installation from that source; follow current OS and
regional developer-verification requirements. Production signing is not configured.
The debug package is separate from the future release package.

On first launch, Android asks for location access automatically. Choose Precise
and allow location while using the app. The setup guide then helps you allow
physical activity, notifications and optional background location. On Android 11+
background access is enabled in Android Settings under Location → Allow all the
time; return to the app afterward. Tap Start automatic recording to begin.
Use manual entry instead skips recording setup and keeps the rest of the app usable.
Reopen the guide from Home or Settings → Set up recording at any time.

Check the last GPS reading before relying on coverage. Keep optional battery
changes under your control. Reopen after reboot; force-stop or revoked permissions
prevent recording.
Do not interact with classification or edits while driving.

Automatic candidates become drives after multiple credible observations. Normal
stops remain in the same trip. Short drives are retained for review. A phone cannot
guarantee driver-versus-passenger or public-transport identification. Missing GPS
does not create invented mileage. Use Start manual GPS / Finish when needed, or
enter a missed trip with a known distance. Pause stops new observations; resume
starts a new coverage anchor.

Review Home/Drives, choose Business or Personal, and use Undo if needed. Open a drive
to edit endpoints, dates, purpose, notes, assigned vehicle or corrected meters.
Original measured distance remains recorded. Keep ordinary commuting distinguishable
in purpose; classification does not guarantee deductibility. Vehicles can be archived
without destroying history. Reports exports business CSV or PDF for an optional
date range using the device timezone. These exclude personal drives, private notes
and raw coordinates. JSON backup includes all local history and recorded routes;
protect that file. Restore JSON backup previews a validated version-1 file before
adding missing drives, vehicles and route points. Existing drives are retained;
credentials and live recording state are not imported. Import accepts up to 64 MiB
per file. Keep the original backup until the restored library is verified.

Sign in after setup or from Home → Sign in using your mileage user account.
The server address is already configured. Existing-history upload and automatic
future-drive/GPS sync are separate, initially unchecked choices. With both off,
signing in stores only a Keystore-protected device token; use Sync now to send
new drives when you choose. Existing sync cutoffs are retained on reauthentication.
With automatic sync enabled, the visible app checks periodically and Android
schedules network-constrained background retries. Android controls job timing;
offline changes stay queued. Review conflicts explicitly. The password is not saved.

Open web dashboard goes to https://luls.lol/mileage/. Sign in there to review the
same synced records. Business drives appear automatically in the company
dashboard after sync; no separate report step is required. You can still create
a report snapshot for formal review. Disconnect removes the device token and cancels sync jobs while retaining
local history. Sign in again is available in Settings after an expired session.
The company cannot remotely enable recording or read personal records/raw routes.

## Map and automatic road-mileage calculation

From Home or Drives, choose **Calculate road mileage** (sign in first). Enter
**Leaving from**, including the city or postcode, tap Search and select the right
place. Do the same for **Destination**. Turn on **Round trip** to include a separately
calculated driving route back. Tap **Calculate road mileage** to see miles and a map.

Choose the date, departure time, classification, purpose and vehicle, then tap
**Save estimated drive**. Save drives you made; the calculated route is an estimate,
not GPS evidence. A round trip saves one entry with both legs included. Android
uses your existing Sync now or opted-in automatic sync setting; browser records
sync with your signed-in account. The calculator does not replace a recorded trip.

Open an existing drive's details and tap **Show route map** for its recorded GPS or
saved estimate. Recorded coverage gaps are not connected. Search sends the text
you enter to Photon / komoot; calculation sends the selected locations to OSRM /
FOSSGIS. Map viewing loads visible-area OpenStreetMap tiles. These features need
internet; manual entries and saved mileage work offline. See [map details](docs/MAPS.md).

## Browser, including iPhone

Open the HTTPS browser app in an ordinary tab. Installation is optional. On iPhone,
Safari's Share menu may offer Add to Home Screen. This is a browser application,
not a native iOS app. **It cannot automatically record drives in the background or
reliably record GPS with the screen locked.** Manual entry is available; optional
foreground web GPS recording has not been built in this preview.

Guest mode supports local manual records without an account. Browser storage may
be cleared or evicted; export backups. Sign in as the mileage user for server sync.
Guest history remains separate; it is not silently uploaded. The review queue has
Business/Personal buttons and right/left swipe classification. Undo restores the
previous decision. Drives supports date/classification/vehicle/source/search filters,
selection and manual entry. Server-connected adjacent trips can be merged. Split
currently divides mileage proportionally and marks both child records as estimates.

CSV import requires `started_at` (ISO timestamp with offset) and `distance_m`.
Optional columns include origin, destination, classification, purpose and rate.
Review the preview and confirm. Duplicate identities are skipped. Export this view
uses the active filters. Export/backup files are plaintext. Cached local data may
be incomplete relative to the whole server account; account export requires online
access. Offline edits remain queued and retry when connected.

Named locations use manual coordinates/labels. Work schedules support weekday/time,
timezone and overnight ranges. Route rules match endpoint labels with deterministic
priority. Enable, preview and explicitly apply matching unclassified drives. Holiday,
vacation, breaks, automatic learned suggestions and geofence-based rules remain planned.

## GPS place names and the Android map

Open **Map** in the bottom navigation, or use the OpenStreetMap card at the top
of Home. The map shows your GPS location. Choose a drive to see its recorded
route, then tap **Review or edit drive**. The full-screen editor shows the map,
editable departure/destination, departure date/time, miles, type and purpose.
Vehicle management is in Settings → Manage vehicles.

Automatic GPS place names are enabled for the live pilot account with the
owner's prior approval. Departure/destination fill from recorded start/end points
after a drive completes. Only those GPS endpoints go to Photon/komoot, which may
log them; full routes and private notes are not sent to that service. Turn this
off in Settings at any time; an explicit opt-out stays off after upgrading.
Custom server connections require the in-app **Enable GPS place names** choice. Missing addresses wait for internet, sign-in and provider
availability; you can type a label at any time. Manual nonempty labels are never
overwritten. GPS time/mileage and the sole active vehicle fill locally.

A planned future destination cannot be inferred from current GPS; choose it when
planning. The route calculator prefills departure from current GPS and provides
a one-way/round-trip estimate. A recorded drive's destination comes from its
actual final accepted GPS point.

## One manager account

The mileage user creates a private one-day invitation in Settings. Share it directly
with the intended manager; the app does not send email. The manager accepts it and
chooses an email/password. Only one manager can be created for this instance. The live company account is already provisioned.

The company starts on **Business drives**, which automatically lists current synced
business drives, dates, endpoints, purposes, miles and expenses. It refreshes every
30 seconds or on Refresh. Edits and moves to Personal/deleted update this current
list after sync. Personal/unclassified drives, notes and route coordinates are
excluded. Date/search filters and CSV export are available. Android Sync now also
sends older business drives; older unsent personal history retains its upload cutoff.

For formal approval, the mileage user filters business drives in Reports, creates a snapshot, checks it,
and chooses Submit to manager. The confirmation lists the types of information
being shared. The manager sees submitted snapshots and can download CSV, JSON, PDF
or XLSX, approve, or return for correction with a note. Personal/unclassified trips,
raw GPS routes, private notes, draft reports and recording-device details are not
available to the manager. A rejected report is corrected by creating a new snapshot;
submitted history is not silently rewritten.

Sign-out clears that account's browser cache after handling unsynced changes. Server
account export/deletion is in Settings; deleting the mileage owner also revokes the
linked manager and devices, while independent Android history remains on the phone.

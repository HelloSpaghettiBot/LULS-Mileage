# CODEX MASTER PROMPT: LULS Mileage

## 1. Mission

Build a production-ready, privacy-focused alternative to MileIQ with two first-class interfaces: a native Android application and a responsive browser application (installable PWA where supported). The working name is **LULS Mileage**; make branding configurable.

Reference product: https://mileiq.com/  
Reference documentation: https://support.mileiq.com/

Study the current publicly documented MileIQ workflows and build equivalent functionality independently. Do not copy proprietary code, artwork, logos, text, or private APIs. Maintain `FEATURE_PARITY.md` with the reference feature, our implementation, test status, and intentional differences. The goal is comparable functionality, not a pixel-for-pixel clone or a claim that we know MileIQ's proprietary detection algorithm.

This is an implementation assignment. Do not stop after producing a plan, design, mockup, or scaffolding. Build, test, and document the real system.

## 2. Platform decision — Android and browser only

There must be no native iOS target, Xcode requirement, Apple Developer account requirement, TestFlight dependency, or App Store publishing requirement in this project.

| Capability | Android APK | Browser/PWA (including iPhone Safari) |
|---|---|---|
| Automatic background drive detection | Yes, subject to OS permissions and restrictions | No |
| GPS recording with screen locked | Native tracking, subject to OS restrictions | Not reliable; not supported as a feature |
| Optional foreground manual GPS recording | Yes | Yes, while the page is active and permission is granted |
| Manual mileage or odometer entry | Yes | Yes |
| Trip review, maps, swipe classification and edits | Yes | Yes |
| Vehicles, work hours and classification rules | Yes | Yes |
| Reports and exports | Yes | Yes |
| Offline support | Full local recording and management | Cached app and available local records; offline edit queue |
| Cross-device synchronization | Optional | When connected to an account |

The Android application is the primary automatic recording device. The browser application is a complete mileage management interface. iPhone users can open the HTTPS site in Safari and optionally add it to their Home Screen; they do not need an App Store application. They can manage trips recorded by an authorized Android device, enter trips manually, import supported records, and optionally record a trip while the browser remains active.

**Do not promise automatic background tracking on iPhone or in any browser.** A service worker, Web Push, installed PWA, Background Sync API, geolocation watch, or a server cannot substitute for native background GPS. If an iPhone user has no Android recording device or external supported source, manual entry and foreground recording are the supported alternatives. Explain this limitation prominently during browser onboarding and recording.

No mandatory subscription, advertisements, pay-per-trip limits, or required third-party paid service for the core product. Android must function without an account. Browser manual management may support a local guest mode; an account is required for cross-device synchronization and durable server storage. No mandatory Google sign-in.

## 3. Architecture

Use a monorepo with independent Android, browser and backend builds. Inspect the actual repository first and adapt to existing conventions where sensible.

```text
/android                 Native Android application
/web                     Responsive browser/PWA application
/backend                 REST API, authentication, database, jobs
/contracts               OpenAPI schema, shared formats, fixtures
/infra                   Docker Compose, reverse proxy and deployment files
/tests                   Integration, end-to-end and route replay tests
/docs                    Architecture, setup, privacy, testing, parity
README.md
.env.example
```

Recommended technology choices:

- Android: Kotlin, Jetpack Compose, Material 3, Room/SQLite, Coroutines, StateFlow, Hilt, location foreground service, Activity Recognition transitions, Google Fused Location Provider with a supported Android location fallback where feasible, WorkManager for deferred jobs only, and MapLibre Native.
- Browser: TypeScript, React, Vite, accessible responsive UI, MapLibre GL JS, IndexedDB (Dexie or equivalent), a service worker with explicit cache versioning, web app manifest, and a typed API client generated from the contract where practical.
- Backend: Python FastAPI, PostgreSQL, SQLAlchemy, Alembic, validated OpenAPI endpoints and a small durable background job mechanism if necessary. PostgreSQL is the source of truth for synced records; Android Room is the source of truth for local recording until synced. Browser IndexedDB holds the local cache and queued edits.
- Infra: Docker Compose, HTTPS reverse proxy compatible with the existing hosting environment, persistent data volumes, automated backup and tested restore. Do not add Redis, Kubernetes, or a message broker unless a measured need justifies them.
- Mapping: configurable tile, geocoding and routing providers with attribution, caching, rate-limit and privacy compliance. The core tracker must not require a routing, map, or address API to record trips.

Check current supported dependency versions, Android target SDK requirements, platform behavior and provider terms using official documentation. Pin compatible versions. Use the latest stable practical SDK, with Android 10+ support where feasible. Record tradeoffs in architecture decisions. Do not rely on experimental APIs as the sole implementation of critical features.

### Hosting boundaries

Deployable design for the LULS network: public web interface on the public-site VPS, backend API and database on the backend VPS. Use a configurable hostname such as `mileage.luls.lol` for the frontend and an appropriate API hostname; these are suggestions, not confirmed DNS records. The former EO backend infrastructure may be reused only after the owner authorizes deployment and verifies available resources. Do not touch unrelated websites, domains, existing databases, files, firewalls or services. Do not revive any retired Endless Online project. Do not deploy, change DNS, publish, or use production secrets without authorization. Provide local development and staging configurations first.

## 4. Android automatic drive detection — highest priority

The application must detect actual drives without requiring a user to start or stop tracking. It must handle normal traffic stops, fuel stops, parking, short drives, highway journeys, tunnels, weak GPS, and multiple journeys in one day. Use a combination of activity recognition, movement, speed, accuracy, optional vehicle Bluetooth association, elapsed time and stationary evidence. Bluetooth is optional, never a requirement.

Implement an explicit, persistent state machine:

```text
IDLE -> POSSIBLE_DRIVE -> ACTIVE_DRIVE -> TEMPORARY_STOP
                       -> POSSIBLE_END -> FINALIZE -> IDLE
Any appropriate state -> PAUSED / RECOVERY / DEGRADED
```

Specify every transition, threshold, timeout and recovery behavior. Persist active session state and committed points atomically. Use elapsed realtime for intervals where available, and UTC timestamps for records. Handle out-of-order readings and clock changes.

Initial tunable heuristics, not guaranteed production defaults:

- Investigate driving activity or sustained movement around 8–12 mph; do not use speed alone.
- Start confirmation using multiple observations and credible displacement.
- Maintain a bounded, permission-compliant low-power location buffer to recover the start of the drive when possible.
- During active drives, request location updates around every 3–10 seconds, adjusting for movement and accuracy.
- Evaluate stationary periods adaptively; do not end trips at traffic lights or ordinary congestion. Use walking or other exit evidence to help finalize a trip. Evaluate a configurable 5–15 minute stationary window.
- Flag short candidate trips for review rather than silently losing them. A tentative 0.5-mile default can be used for filtering, not deletion.
- Distinguish likely vehicle travel from walking, cycling and public transport where evidence allows. Clearly acknowledge that a phone cannot reliably identify the driver versus passenger in all situations.

Build a manual Android start/stop mode, pause/resume, quick tracking status, and optional vehicle selection. Avoid any interaction requirement while driving.

### Android background reliability

Implement valid permission and service flows for all supported Android releases. Verify current official Android guidance before coding: https://developer.android.com/develop/sensors-and-location/location and https://developer.android.com/develop/background-work/services/fgs

- Request foreground precise location and activity recognition in context; request background location separately when needed and explain why.
- Declare appropriate foreground service types and permissions. Follow background-start restrictions and location while-in-use rules. Use documented, tested activation paths; do not assume an activity recognition broadcast always permits a location foreground service to start.
- Implement a visible tracking notification where required, with safe pause and status controls.
- Recover interrupted sessions after ordinary process death and reboot where OS rules permit. Use boot handling only when supported by the platform and user settings. Do not claim recovery after force-stop or permission revocation.
- Respect manufacturer battery restrictions. Give optional user-directed battery optimization guidance and show degraded status when needed; do not silently bypass restrictions.
- WorkManager is for synchronization, backup and deferred tasks, not continuous GPS recording.
- Persist data without internet access; never require server connectivity to start or finish a drive.
- Clearly warn users about missing tracking coverage. Never manufacture mileage to fill an unobserved interval.

### Battery management

Use low-power activity monitoring while idle, short-lived confirmation sensing, higher-accuracy location during active travel, and adaptive stationary sampling. Avoid a permanent high-rate GPS request. Use bounded memory and batching without sacrificing durable checkpoints. Provide balanced and high-accuracy modes. Measure idle and active battery drain on real Android devices and record the test conditions.

## 5. Accurate mileage and route processing

Store GPS points with UUID, session ID, UTC timestamp, elapsed realtime where available, latitude, longitude, horizontal accuracy, speed, bearing, altitude and quality flags. Preserve original observations separately from filtered or simplified display geometry.

Calculate mileage from accepted consecutive points using a robust geodesic formula. Store distances internally in meters and monetary values with decimal precision or integer minor units. Display miles or kilometers based on preferences. Round only at defined reporting boundaries.

Implement noise and drift filtering, duplicate rejection, impossible jumps, speed/accuracy-aware filtering, stationary handling, gap detection, route simplification for visualization, and quality scores. Do not discard legitimate slow movement or sharp turns merely because they differ from a straight line.

If a tunnel or missing GPS period requires a distance estimate, label it and preserve the measured portion separately. Do not connect widely separated points as though the straight line were an exact observed road distance. Optional map matching or route estimates must be distinguishable from actual GPS measurements. Keep original computed distance, edited distance and revision history.

Add reproducible route fixtures with known distances, a GPS playback simulator and unit tests. Report measured error versus a trustworthy reference, such as a calibrated odometer or independently verified route. Target 1–3% error in normal conditions and 98% qualifying-trip detection in controlled testing, but never claim these are achieved without evidence.

## 6. Browser and PWA experience

Build a real mobile-first browser application for Safari on iPhone, Chrome on Android, and supported desktop browsers. Design for narrow screens, safe areas, touch gestures, keyboard navigation, screen readers and reduced motion. Do not require installation: an ordinary HTTPS browser tab must work. Provide optional Home Screen installation guidance appropriate to the browser.

Browser home screen:

- Current month mileage, business, personal, unclassified and reimbursement totals.
- Review queue with trip cards, route preview, date, distance, origin, destination and swipe classification.
- Sync status, last successful sync, pending changes and recording source labels.
- Automatic recording availability clearly explained. Show `Android recorder last seen` only for authorized devices and never imply that the browser itself is recording in the background.
- Quick manual trip, import, report and vehicle actions.

Implement complete browser support for trip history and filtering, trip details, edits, merging/splitting, named locations, frequent-route rules, work hours, vehicles, reimbursement rates, reports, account/device settings and data management. Use shared product terminology and consistent calculations across platforms.

### Foreground browser recording (optional mode)

Use the Geolocation API over HTTPS after explicit consent and a user-initiated Start Trip action. Show active recording, live distance, GPS accuracy, elapsed time, and Stop/Pause actions. Persist observations and session state to IndexedDB while received. Handle permission denial, location errors, visibility changes, reloads and browser termination. Show a persistent warning that locking the phone or switching away may suspend recording. Screen Wake Lock can be offered where supported; it is not a background tracking guarantee. On return, clearly identify gaps and allow correction or manual completion. Never silently fabricate missing points. Do not represent foreground browser recording as equivalent to Android automatic tracking.

### Offline browser behavior

Cache the application shell and previously fetched, authorized records; make it clear which records are available offline. Queue local modifications durably and use retries on next launch, focus or network reconnection. Do not depend on Background Sync availability, particularly in Safari. Protect user data from cross-account cache leakage; clear account-specific cache on logout as appropriate, with explicit handling of unsynced edits. Warn that browser storage may be evicted or cleared and is not a guaranteed permanent archive. Allow manual export/backup and sync when online. Do not cache authenticated responses indiscriminately in the service worker.

## 7. Unified trip model and review workflow

Every trip includes:

- ID, source device, source type (automatic Android, manual, foreground web, import, estimated), timestamps and original timezone.
- Origin and destination coordinates, addresses and named locations where available.
- Actual recorded route, GPS quality, measured distance, estimated portion and user-corrected distance as separate values.
- Vehicle, business/personal/unclassified state, purpose, category, employer/customer, notes, parking, tolls and applicable rate.
- Created/updated version, classification provenance, report status and revision history.

Swipe right for business, left for personal, with accessible buttons, undo and multi-select. Include tap-to-open details and a review queue. Manual user decisions override automated rules. Provide date, vehicle, classification, category, distance, location, employer, customer, source and report-status filters, search and pagination.

Support editing dates/addresses/purpose, changing assigned vehicle, correcting distance, merging adjacent trips, splitting a route at a selected point, soft deleting/restoring and permanently deleting where authorized. Merges/splits must preserve lineage and avoid double counting. Provide transactions and tests for mileage conservation; flag a split estimate when the exact distance cannot be derived.

Support custom business and personal purposes, including client visits, deliveries, work sites, ordinary commuting, shopping, medical, charity, and other. Ordinary commuting must remain distinguishable from potentially eligible business miles. No tax eligibility is guaranteed by a classification.

## 8. Automatic classification and saved locations

Implement work schedules with configurable days, times, overnight shifts, multiple schedules, breaks, holiday and vacation exceptions, employers and timezone semantics. Classification by work hours is optional and must not be described as proof of deductibility.

Support named locations (home, work, clients, job sites, airports and arbitrary locations), adjustable geofence radii, editable labels, address search or map pins, favorites, optional rules and offline geocoding queue. Treat home/work coordinates as sensitive. Use manual naming even if an external geocoding provider is unavailable.

Recognize repeated route patterns using origin/destination proximity, direction, time/day, vehicle and past classifications. Offer rules after consistent user decisions rather than silently learning overly broad rules. Use deterministic logic first; no LLM or paid AI API is required. Provide a rule preview, explanation, priorities and undo. Example precedence: explicit user decision, specific route, saved location, vehicle, work schedule, learned suggestion, unclassified. Resolve conflicting rules deterministically and log the applied rule version.

Allow users to disable automatic classification, edit rules and apply changes to future trips or explicitly selected existing trips. Do not silently reclassify reported or manually confirmed drives.

## 9. Vehicles and organizations

Unlimited vehicles, with optional nickname, make, model, year, plate, annual beginning/ending odometer, default assignment, custom rates and Android Bluetooth association. Vehicle identification can be corrected after a drive. Allow archiving and per-vehicle mileage totals without destroying history. Support annual odometer reconciliation without double-counting actual GPS trips.

Support multiple employers or businesses, customers, and purpose categories. Personal-use mode must work without a company account. Fleet management, team invitations, manager approval, company reporting and accounting integrations are future optional modules; do not let them delay the individual app. If built later, managers should only receive authorized submitted information and never personal routes by default.

## 10. Dashboard, reimbursement and reports

Show today, week, month, quarter and year-to-date mileage, business/personal/unclassified totals, trip count, vehicle breakdown, reimbursement estimate and tracking health. Display historical trends and actual calculated data, not static demo totals. Dashboard totals must use the same distance and classification semantics as reports.

Separate employer reimbursement rates from tax mileage estimates. Support custom rates and versioned official rates by country/category/effective date. Begin with US business, medical, charity and eligible moving mileage categories. Use official IRS publications as the source: https://www.irs.gov/tax-professionals/standard-mileage-rates. Do not invent or hardcode an unverified future-year rate. Provide source, effective date, administrator update/import process and historical rate selection. Distinguish estimated deduction amount from actual tax savings or reimbursement owed.

Generate PDF, CSV, XLSX and JSON exports. Android exports must work offline; browser exports should work from available local data or a server snapshot, and clearly warn when cached records are incomplete. Use a versioned report calculation contract and golden fixtures to keep Android/web/backend totals consistent.

Reports include reporting period, optional user/company name, vehicle, trip date, origin/destination, purpose, distance, rate, reimbursement, parking/tolls, total eligible miles, and optional signature/approval fields. Include only requested personal data; exclude personal route details from business reports by default. Support custom date ranges, vehicle/category/employer filters, report history, status, print, download and share. Report snapshots must not silently change after later edits; allow a new version or explicit correction. Escape spreadsheet formula injection in user-controlled CSV/XLSX fields.

Support manual missed trips with distance, date, endpoints, odometer readings, vehicle, purpose, notes and expenses. Optional road-route estimates must be labeled. Support CSV import with mapping preview, date/unit validation, duplicate detection and explicit approval before commit. Add GPX import/export where practical; never claim that imported or estimated data was captured by this app.

## 11. Data and API architecture

Define normalized entities and indexes for user profiles, accounts, devices, vehicles, trips, GPS points, segments, tracking sessions/events, revisions, expenses, saved locations, schedules, classification rules/history, frequent routes, employers/customers, rate tables, reports/report trips, sync cursors, operation logs and tombstones. Use stable UUIDs. Implement migrations, foreign keys, ownership constraints, transactions and retention policies. Separate raw points from derived route geometry and avoid sending all raw points for every trip-list request.

Design a versioned API (`/api/v1`) with OpenAPI schema, consistent errors, typed validation and pagination. Include:

```text
/auth/register, /auth/login, /auth/logout, /auth/refresh
/auth/password-reset, /me, /me/export, /me/delete
/devices, /devices/{id}/revoke
/sync/push, /sync/pull
/trips, /trips/{id}, /trips/{id}/route
/trips/{id}/split, /trips/merge
/vehicles, /locations, /rules, /schedules
/employers, /customers, /rates
/reports, /reports/{id}/download
/health, /ready
```

The endpoint list is illustrative; choose consistent REST methods and resource names, document permissions and use database constraints in addition to API validation. Avoid insecure direct object references. Keep health endpoints free of personal data and secret configuration.

### Optional accounts and device pairing

Android local mode is fully usable without signup. Offer opt-in account creation and an explicit choice to upload existing trip history or only future drives. Enable the browser to access the same authorized account after sign-in. Provide device labels, last sync time, recording-device settings, revocation, and optional QR/device pairing using short-lived, single-use tokens. A paired Android recorder must have informed owner consent; never silently track another person's device. No covert surveillance, remote enabling of GPS tracking or hidden location collection.

Support email/password or another maintainable secure authentication method, email verification and password reset where configured. Development-only test accounts must not be shipped to production. Use secure browser session cookies with CSRF defense when applicable, Android Keystore-backed token storage, session rotation/revocation and rate limits. Never store plaintext passwords or secrets in source control.

### Offline-first synchronization protocol

Use a durable outbox per client with operation UUIDs, resource IDs, base revisions, timestamps and retries. Push idempotently; pull incremental changes using an opaque server cursor. Server operations run in transactions and acknowledge only committed data. Backoff on transient failures and handle expired sessions without deleting local data.

- Replaying a sync request must not duplicate trips or expenses.
- Use revision-based conflict detection. Explicit user classification should not be overwritten by stale automatic classification. Show conflicts that cannot safely be merged, especially corrected mileage, report status, split/merge and deletion.
- Preserve GPS point identity and source lineage. Batch/compress route uploads with size limits.
- Propagate deletion tombstones and enforce server authorization. Define safe tombstone retention and client reset behavior.
- Detect overlapping drives from multiple recorders and suggest duplicate review. Do not silently merge unrelated passenger or vehicle trips.
- Support switching the primary recorder and browser review without double counting.
- Show offline, pending, syncing, up-to-date, conflict and error states with actionable recovery.

Test Android recording offline, reconnecting, browser review, browser edit, Android receiving the edit, account/device revocation, concurrent edits and repeated requests. Do not couple successful native trip recording to successful upload.

## 12. Privacy, security and user control

Treat location history, home/work addresses, trip notes and reports as sensitive personal information. Minimize collection, show consent and tracking status, allow pause and stop, offer data retention controls, provide account and data export/deletion, and never sell location data or embed advertising trackers.

Use HTTPS, secure authentication, strong password hashing (e.g. Argon2id), least-privilege database credentials, Android Keystore-backed key storage, appropriate local encryption for sensitive records/backups, strict tenant isolation, input validation, rate limiting, restrictive CORS, CSP, CSRF protection as applicable, secure headers, dependency audits and redacted logging. Never put GPS coordinates, addresses, tokens or raw reports into external crash telemetry. Keep backup secrets outside repository. Do not claim end-to-end encryption unless actually implemented and verified; document what the server can read to provide the requested sync/report functionality.

Disclose map/geocoder/routing requests to external providers, including coordinates when sent. Respect OpenStreetMap and provider attribution and usage policies; do not assume unrestricted public tile/Nominatim capacity or cache rights. Support local distance calculations and manual labels without maps. Use configurable providers or separately authorized self-hosting.

On account deletion, revoke credentials and apply documented deletion/backup expiration policies; provide a choice about independent Android local history. Offer local-only deletion, export and restore with version validation. Prevent cross-user records from appearing on shared browsers. Publish a clear privacy policy and terms, and provide a data-request contact placeholder to be filled by the owner before public launch.

## 13. UI requirements

Build an original, polished, uncluttered interface for Android and browser. Use the same terminology, accessible icons, responsive layouts, light/dark themes and clear visual hierarchy. No advertisements or upsell screens. Mobile navigation: Home, Drives, Reports, Vehicles, Settings. Desktop browser can use a sidebar plus main content.

Required screens: onboarding/permissions, dashboard, review queue, trip history, trip detail/map, manual entry/import, reports, vehicles, named locations, schedules/rules, reimbursement settings, tracking diagnostics (Android), device/sync settings, account/privacy, help and about. Include loading, empty, offline, errors, permission-denied and recovery states. All actions must work; no placeholder buttons. Use original branding/assets and do not reproduce the reference product's proprietary interface artwork.

## 14. Tracking health, notifications and diagnostics

Android health center: precise/background location, activity permission, notification availability, battery restrictions, last credible reading/activity event, recorder state, last recorded drive, active session recovery, pending sync and last backup. Provide appropriate system settings links and a test-recording flow. Distinguish last known state from verified active state. Include a sanitized diagnostics export excluding coordinates and addresses by default.

Configurable Android notifications: tracking status, completed drive, unclassified drives, weekly/monthly review, interrupted recording, missing permissions and sync failure. Browser notifications are optional and permission-based; do not use notifications to simulate background tracking. Support in-app reminders without requiring Web Push. Avoid notification spam and never require interaction while driving.

## 15. Testing and acceptance criteria

Create unit tests, deterministic GPS replay tests, Android instrumentation tests, browser component/end-to-end tests, API integration tests, migration tests and cross-platform contract fixtures. Use realistic synthetic routes and consented test traces, not private user location history in the repository.

Tracking scenarios: ordinary city and highway driving, traffic jams, traffic lights, drive-throughs, fuel stops, parking garages, tunnels, poor GPS, walking, cycling, public transport, short trips, passenger travel, long journeys, multiple trips, screen lock, switching apps, Android process death, reboot, force-stop behavior, low battery, airplane mode, permission revocation and OEM restrictions. Test graceful loss of tracking rather than promising impossible recovery. Verify timezone changes, DST, midnight/year boundaries, short and long trips, route estimates and mileage rounding.

Browser scenarios: iPhone Safari ordinary tab and Home Screen where available, Android Chrome, desktop Chrome/Firefox/Safari as supported, narrow viewport, touch gestures, offline startup, storage quota/eviction handling, page visibility loss during foreground recording, session expiration and cross-account cache separation. Real iPhone checks are still required for browser compatibility, but no native iOS application or App Store account is required.

Sync/security scenarios: duplicate pushes, network loss mid-upload, concurrent edits, tombstones, reinstallation, device revoke, unauthorized resource access, CSRF/XSS, malformed import, CSV formula injection, backups and restore, rate limiting, migration and tenant isolation. Ensure reports agree across interfaces for identical fixtures.

### Definition of done for initial release

- Signed Android release APK build instructions and a locally buildable working APK; if signing credentials are unavailable, produce a debug/test APK and document the missing release-signing step rather than pretending it is signed for production.
- Native Android automatic tracking works on tested physical devices with screen locked, within documented OS limitations.
- Full Android local mode works without an account or network for recording, review, manual entry and reports.
- Responsive HTTPS-ready browser app supports full management workflows, offline cached access and queued edits, with clear background-tracking limitations.
- Android-to-server-to-browser synchronization and reverse edit synchronization pass integration tests.
- No duplicate accumulation in replayed sync scenarios; committed location observations survive ordinary process failure.
- Accurate, reproducible distance/reimbursement calculation tests and PDF/CSV/XLSX/JSON exports.
- No critical security, build or data-integrity defects in the tested release scope.
- Actual battery usage, trip detection rates and distance error documented with devices/test conditions. Treat 98% detection and 1–3% mileage error as engineering goals, not established facts.
- Document every untested device, known limitation, incomplete feature and required external dependency honestly.

## 16. Build and deployment deliverables

Provide a complete repository with Gradle wrapper, locked dependencies, reproducible local commands, lint/test commands, `.env.example` without real credentials, database migrations, Docker Compose, health checks, persistent storage, staging configuration, backup/restore scripts, and safe deployment/rollback documentation.

Android: installable APK for direct distribution through itch.io, GitHub Releases or the owner's website. Also include optional AAB build configuration for future Play Store distribution, but do not make Play Store publication a prerequisite. Verify applicable Android developer verification and direct distribution requirements for the intended release region before shipping; do not claim sideloading is always unrestricted. Document safe install/update instructions, consistent application ID and signing key continuity, APK checksum and release notes. Do not commit private signing keys, publish to external services or modify production infrastructure without authorization.

Browser: deployable static frontend (or documented server build if necessary), PWA manifest, original icons, service worker, HTTPS instructions, configurable API URL, Safari Home Screen instructions and accessibility checks. Avoid promising install prompts or capabilities on browsers that do not support them.

Backend: Docker images, migration command, database initialization, authentication setup, configurable email provider, API docs, monitoring and health endpoints, encrypted transport instructions, scheduled backup configuration and restore verification. Provide a local dev setup with no paid services required. Use explicit production configuration checks.

Required documentation:

- `README.md` — overview, quick start and supported platform matrix
- `BUILD.md` — Android, web and API builds, signing and release
- `ARCHITECTURE.md` — components, data ownership and decisions
- `TRACKING_ENGINE.md` — state machine, thresholds, permissions, recovery
- `SYNC_PROTOCOL.md` — idempotency, revisions, conflicts, tombstones
- `API.md` / OpenAPI schema — API contracts
- `PRIVACY.md` — collection, consent, retention and provider disclosures
- `SECURITY.md` — threat model, secrets, vulnerability reporting
- `TESTING.md` — commands, fixtures, actual results and limitations
- `FEATURE_PARITY.md` — reference features and implementation status
- `DEPLOYMENT.md` — VPS/staging/production setup, backups and rollback
- `USER_GUIDE.md` — Android install, iPhone browser usage, review and exports
- `CHANGELOG.md` and `IMPLEMENTATION_STATUS.md`

## 17. Implementation order and operating instructions

1. Inspect the existing workspace. Record existing relevant code, constraints, available SDKs and dependencies. Preserve unrelated files. Define architecture, contracts, acceptance tests and parity checklist.
2. Build native Android foundation, database and permissions. Implement route filtering, durable state machine, native tracking and GPS replay tests. Prove the tracker before polishing the dashboard.
3. Complete local Android trip review, swipe classification, vehicles, schedules, manual entry, reports and tracking health. Build a test APK.
4. Implement backend authentication, tenant isolation, schema and offline sync endpoints with idempotency/conflict tests.
5. Implement browser/PWA workflows, offline IndexedDB storage, sync and responsive UI. Verify the Android recorder -> backend -> browser workflow end to end.
6. Add recurring-route rules, named locations, imports, report parity, optional foreground browser recording, export/restore, accessibility and privacy controls.
7. Harden security, battery usage, device recovery, performance and real-world accuracy. Build release artifacts and prepare local/staging deployment files.
8. Finalize parity/status documentation with actual build/test outcomes and known limitations. Do not publish or deploy without permission.

Throughout implementation:

- Make actual code changes, run builds/tests frequently and fix failures.
- Do not fabricate test results, GPS points, users, production data or successful deployments. Use isolated demo fixtures only in development/test mode.
- Never present a mock tracking engine or an inert control as complete.
- Maintain an implementation checklist with `planned`, `implemented`, `automated-tested`, `device-tested`, `blocked` and `deferred` statuses as appropriate.
- If a required tool, signing key, Android device, real iPhone browser or hosting credential is unavailable, continue with unblocked work and document precisely what remains to be verified.
- Do not remove unrelated projects or modify system-level files. Avoid destructive operations and request owner authorization for production changes.
- Prefer simple, maintainable dependencies. Document assumptions. Do not introduce a paid external service without approval.
- Do not start a native iOS build or pursue Apple App Store distribution; this scope intentionally excludes them.

## 18. Final expected product

An Android user installs LULS Mileage, grants the required permissions, drives with the phone in a pocket, and later sees the recorded trip and actual mileage with a route and business/personal review controls. They can work offline indefinitely and choose whether to synchronize.

A user on an iPhone, tablet or computer visits the browser application, signs in if they want synchronized records, reviews the trips collected by their authorized Android recorder, edits classifications and generates reports. They can also enter their own manual mileage or use an explicitly foreground-only recording mode. No Apple App Store membership is needed for this browser experience, and no automatic iPhone background tracking is promised.

The result must be a practical, independently implemented MileIQ alternative with unlimited trips, original branding, accurate records, low-power Android tracking, a full browser management interface and optional self-hosted synchronization.

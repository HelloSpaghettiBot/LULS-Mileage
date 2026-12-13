# Implementation status

Scope update, December 12, 2026: full product is for **one mileage user plus one
manager account**. Source is on SURFACE_DATA; all builds and automated checks are
on the authorized 403 VPS. The approved debug APK and QR code are published on
https://luls.lol/apps/#luls-mileage. The live pilot dashboard/API are deployed at https://luls.lol/mileage/.

Statuses: `planned`, `implemented`, `automated-tested`, `device-tested`, `blocked`,
`deferred`. An implemented UI is not evidence of physical tracking reliability.
**Initial release definition of done is not met.** This is a substantial first
development iteration, with real code and tests rather than a mock/scaffold.

| Area | Status | Evidence / remaining work |
|---|---|---|
| Workspace, monorepo, original brief, architecture/contracts | implemented | Source on mounted allowed drive; dedicated VPS working directory |
| Kotlin state machine, route filtering, short-trip preservation | automated-tested (initial tests) | 19 checks passed, including missing-GPS and recovery regressions |
| Durable Android observation/session SQL commits | implemented | WAL/FULL transactions; instrumentation required |
| Android permissions, visible location service, activity/fallback integration | implemented | Build/device verification in progress |
| Native local review/manual entry/edit/vehicles/CSV/PDF/JSON restore | implemented | APK build passed; runtime and physical interaction checks pending |
| OpenStreetMap routes, road-mileage and round-trip calculator | implemented | Android/dashboard 0.1.3: visible map, approved live GPS place-name fill, editable miles/date/time; build-only owner testing |
| Native sign-in, Keystore, opt-in automatic sync and conflicts | implemented; runtime verification pending | Public endpoint configured; credentials omitted; 10 native workflow checks prepared; prior emulator startup timed out; owner stopped VPS tests |
| Backend auth, usernames, one manager, device revocation | automated-tested | 20 checks passed on SQLite and PostgreSQL 16.16; both live roles verified over HTTPS |
| Backend sync replay/conflicts/tombstones/route identity | automated-tested | Integration tests; long-term retention/compaction planned |
| Automatic company business-drive view | implemented | Synced business details are immediately visible; personal drives/notes/routes excluded; owner testing |
| Report snapshots, manager sharing/review, CSV/PDF/XLSX/JSON | automated-tested | Authorization, immutability and export checks |
| Transactional merge/proportional split | automated-tested | Conservation and idempotency; exact GPS split planned |
| Browser management, forms, filters, gestures, reports | implemented | Type check, production bundle and both Chromium E2E workflows passed |
| Browser offline queue and account isolation | automated-tested | 13 storage/domain tests plus mobile/desktop/offline/account-isolation E2E passed |
| Browser named locations/work schedules/explicit route rules | implemented | Overnight semantics tested; full exception/rule system planned |
| Versioned Alembic schema | implemented | Upgrade and schema comparison passed on SQLite and PostgreSQL |
| PostgreSQL development cluster | automated-tested | Disposable loopback-only cluster; stopped after checks |
| Staging Docker/proxy files, encrypted backup scripts | implemented | Templates only; synthetic encrypted age backup/restore passed; operational setup pending |
| Android APK, lint and checksum | build passed; runtime checks in progress | Debug APK builds; zero lint errors; owner requested no further VPS tests |
| Android physical reliability, battery and accuracy | blocked | Owner confirmed 0.1.1 install, permissions and login; real-drive checks pending |
| Real iPhone Safari and install behavior | blocked | No physical iPhone session available |
| Production signing, owner privacy contact and publication | blocked | Debug APK publication approved and complete; API/PWA pilot is live; production signing/contact remain open |

## Remaining implementation before full release

- Native schedules, named locations and full rule UI; broader native filters,
  swipe gestures, bulk review and offline XLSX.
- Foreground-only browser GPS recording (optional); broader map provider selection
  and browser route-detail parity. OSM route viewing and estimation are implemented.
- Work schedule breaks, multiple exceptions/holidays/vacation, employer/customer
  management, deterministic location/vehicle rules and learned route suggestions.
- Vehicle annual odometer/reconciliation, Bluetooth association and custom rates;
  recorder overlap suggestions and primary-device changes.
- Client selection of the implemented official effective-date reference tax-rate
  table, separate from employer reimbursement; versioned update/import workflow.
- Browser backup restore, large-file streaming restore, local permanent
  deletion/retention, app-level location database encryption and per-record erasure.
- Broader native migration/instrumentation/lifecycle suites, real route
  replay corpus, broader browser engines/accessibility checks and recovery tests.
- Security/dependency audit, password reset/email delivery plan, production DB
  privilege review, image digest pinning, backup retention, owner-key restore drill and operational
  monitoring. No production-readiness claim until these gates are addressed.

Never claim 98% detection, 1–3% measured road-distance error, a battery benchmark,
force-stop recovery, background browser/iPhone tracking or a production deployment
without evidence. The approved APK/QR files, Apps card and Mileage-specific dashboard/API routes are deployed. Existing unrelated site services remain outside this scope.

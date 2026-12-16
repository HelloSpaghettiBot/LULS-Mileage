# 0.2.0 — Local mileage and PDF reimbursement reports

- Remove accounts, login, sync, company dashboard and the VPS backend.
- Keep existing Android local records and signing identity on upgrade.
- Call map providers directly, including independent return legs and GPS endpoint names.
- Add PDF mileage/rate/parking/toll breakdowns and totals, generated locally.
- Add editable saved employer rates, parking and tolls in Android drive details.
- Static browser logbook, cached app shell and local records with no private API calls.
- Preserve JSON/CSV exports and business-report privacy.

Physical drive accuracy and battery testing remain pending.

# Changelog

## 0.1.3 — December 12, 2026

- Put OpenStreetMap on Android Home and a dedicated Map tab with current GPS and drive selection.
- Replace the technical editor with a full-screen map, editable place names, miles, date/time pickers and simple business/personal controls.
- Add Photon/komoot GPS endpoint address fill, enabled for the live pilot with the owner's explicit approval and a Settings opt-out; preserve manual labels and keep lookup separate from recording. Custom servers require opt-in.
- Prefill planner departure from current GPS and automatically assign the sole active vehicle to recorded drives.
- Show synced business drives automatically on the company dashboard, including edits; keep personal drives, notes and raw routes private.
- Include business-drive history on Android sync while preserving the older personal-history cutoff.
- Build-only owner test release; no VPS test suites.

## 0.1.2 server hotfix — December 12, 2026

- Isolate the private PostgreSQL service IPC and `/dev/shm` to prevent missing shared-memory errors and sync HTTP 500 after runtime-user logout.
- Restart only the Mileage database/API; keep accounts, data and the current APK.

## 0.1.2 development — December 12, 2026

- Add OpenStreetMap route maps in Android and the user dashboard.
- Search leaving/destination places and calculate road mileage, including a separate return leg for round trips.
- Save explicit estimated drives with date/time, classification, purpose and vehicle; keep route plans separate from original GPS.
- Preserve estimates through sync and backup; identify estimates/round trips in exports while keeping geometry out of manager reports.
- Rate-limit/cache provider calls and document third-party search/routing/tile use.

## 0.1.1 development — December 12, 2026

- Add Android username/password sign-in and explicitly opt-in dashboard sync.
- Deploy the user/company HTTPS dashboard with private PostgreSQL on the 403 VPS.
- Keep live credentials only as server-side password hashes, outside source/APK.
- Request location on first launch and guide activity, notifications and background access.
- Offer a single Start automatic recording action and optional manual-only setup.
- Remember completed setup, recheck permissions after Settings and support denial recovery.
- Keep app data and signing identity during the version-code 2 upgrade.

## 0.1.0 development — December 12, 2026

- Created Android/browser/backend monorepo on SURFACE_DATA with the product brief.
- Added native tracking engine, durable checkpoints, quality filtering and replay.
- Added Compose local mileage management, permissions/service and opt-in sync.
- Implemented owner plus invited manager authorization, offline sync, report
  snapshots, transactional merge/split and four server report export formats.
- Added responsive browser/PWA, account-separated offline storage, management,
  CSV previews, rule previews and explicit manager submission/approval.
- Added offline Android business PDF/CSV periods, durable pending exports and
  validated transactional JSON backup restoration with explicit preview.
- Fixed native concurrent sync, reconnect cutoff and recorder shutdown races.
- Added Android emulator UI, GPS service, SQLite, Keystore and HTTPS sync tests.
- Added VPS-only automated suites, initial migration, staging examples and docs.
- Published the owner-approved debug APK with an Apps card and QR download.
- This preview has no production API/PWA deployment or release-signing configuration;
  physical reliability, remaining parity and security/backup gates remain open.

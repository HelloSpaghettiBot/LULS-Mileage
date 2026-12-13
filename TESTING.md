# Verification record — December 12, 2026

All builds/tests run on `192.236.168.86`, the owner's 403 VPS, using sequential
project-owned scopes with `CPUQuota=100%` and `MemoryMax=2500M`. No local builds
or checks were run. Existing VPS services were not restarted or repurposed.

| Check | Observed result |
|---|---|
| Kotlin core unit/replay/calculation suite | 19 passed |
| API integration suite, SQLite | 20 passed |
| API integration suite, disposable PostgreSQL 16.16 | 20 passed; cluster stopped afterward |
| Browser TypeScript check | Passed |
| Browser IndexedDB/domain/outbox tests | 13 passed |
| Browser production build | Passed |
| Alembic initial migration generation, SQLite upgrade/schema comparison | Passed |
| Native debug APK/lint | Build passed; zero lint errors; runtime workflow checks in progress |
| Browser production-shell/offline and owner/manager E2E | 2 passed in Chromium; mobile and desktop viewports |
| Encrypted PostgreSQL backup/restore | Passed with synthetic data and an ephemeral age key; owner operational key not provisioned |
| Physical Android install/permissions/login | Owner confirmed 0.1.1 installs, permission setup and user login work |
| Real-drive Android / real iPhone Safari | Not run |

The API/storage tests include exact replay after a lost acknowledgment, immutable
attempt bodies, version conflicts, user classification precedence, cursor/tombstone
handling, route UUID collisions, device revocation/session rotation, CSRF/Origin,
manager access denial, draft-report secrecy, submitted snapshots, formula injection,
report exports, account deletion and merge/split distance/expense conservation.

The APK compiles and packages with API 36 and compatible pinned Compose libraries.
Lint reports no errors. Android emulator tests are being run for native UI,
SQLite persistence, pause privacy, Keystore tokens and HTTPS synchronization.
A software-only API-29 emulator is used because the VPS has no KVM device.
No physical-device, battery or road-accuracy result is implied.

The API test client emits one upstream Starlette/httpx deprecation warning; tests
pass. This does not replace a dependency/security audit. PostgreSQL tests use only
a dedicated `mileage_test` database in a project-local disposable cluster. The test
script refuses to clear another PostgreSQL database. No system package or database
service was installed; downloaded package contents were extracted under project tools.

## Reproduce

Use BUILD.md for environment setup and `scripts/check-vps.sh` inside the required
scope. `scripts/postgres-test.py` runs API checks against the isolated PostgreSQL
cluster. `scripts/browser-test.mjs` starts an isolated loopback test API and runs
Playwright against the built frontend. GPS fixture playback:
`./gradlew :core:replay -Pfixture=../../contracts/fixtures/synthetic-equator.csv`.
Only synthetic traces/accounts belong in the repository or test screenshots.

## Release-blocking physical scenarios

Test city/highway driving, slow congestion/lights, fuel/parking/garages, tunnels,
poor GPS, cycling/walking/passenger/public transport, short/multiple/long drives,
screen lock, process death, reboot, force-stop, low battery, airplane mode,
permission revocation, OEM policies, timezones/DST and midnight/year changes.
Record actual device/build/permission/battery conditions, independently verified
distance reference and detection denominator. Synthetic replay does not establish
real road accuracy or detection probability. There is no current battery benchmark.

Test ordinary-tab and Home Screen iPhone Safari, narrow touch layouts, keyboard/
screen readers/reduced motion, offline first reload, quota/eviction, expiring sessions,
shared-browser account changes and original APK upgrade signing. Chromium emulation
alone does not count as physical iPhone or Android testing.

## Public installation candidate

The owner explicitly approved publishing the debug APK, then requested an entry
on the existing LULS Apps page. The Apps card, APK and QR image were published
as static files; nginx configuration and security pages were not changed.
HTTPS responses for the APK and QR image are 200. The downloaded APK checksum
matches the signature-verified build:

`29fa67f743ffc35bf2e1de78c61ecacc00de4b1027d7d6500c23bbe2497c91e8`

- Apps entry: https://luls.lol/apps/#luls-mileage
- APK: https://luls.lol/downloads/luls-mileage/LULS-Mileage-latest.apk
- QR image: https://luls.lol/downloads/luls-mileage/download-qr.png

Version 0.1.1 is published on the Apps page and GitHub as a pilot prerelease; the QR points to the stable latest-APK URL. Its signing certificate matches 0.1.0 for an in-place upgrade. The owner confirmed that 0.1.0 installs and opens. Version 0.1.1 adds a startup
permission guide in response to their feedback; the owner confirmed that the updated APK installs and that permissions and user login work. Real-drive
results are still pending. Publication is not evidence of physical-device reliability.

## Live pilot verification

The user and company roles both passed real HTTPS login, secure scoped-cookie,
identity and logout checks through `/mileage/api/v1`. The company received 403 for
private trip records. Tests used the live credentials only in process memory;
their values are absent from source and verification records. The updated API
suite has 20 passing checks on SQLite and PostgreSQL, including username login,
existing provisioned-password authentication and the dashboard cookie mount path.
The updated web unit suite has 13 passing checks and both Chromium E2E workflows
passed. The `/mileage/` build completed. Android 0.1.1 verification remains in progress.

## 0.1.2 map update

The owner requested stopping VPS tests and publishing after the build. The running
check pipeline was stopped; no new API, browser or native workflow pass is claimed
for 0.1.2. The new regression checks are included as source for future use.
The prior 0.1.1 software emulator timed out during startup, before app workflow
checks ran. The owner physically confirmed 0.1.1 installation, permissions and login.
Version 0.1.2 uses Android APK assembly and the live Vite build only; phone/map
acceptance testing belongs to the owner. Prior test counts above describe 0.1.1.

Build-only result: Android `assembleDebug` succeeded in 3m 51s and the live Vite
bundle succeeded. Version code 3 retains the installed package and signing
certificate. APK SHA-256:
`48b699025d594a4e7d6c40e38aa787e7e0028a7b3c3104166961d003acb40c03`.

## 0.1.3 simplified map and company sync

Per the owner's standing request, only Android APK assembly and the live Vite
build are requested. No unit, integration, browser or emulator suites are run for
this release. Physical GPS, automatic place lookup, manual overrides and company
visibility await owner testing. The owner explicitly approved automatic Photon
endpoint lookup for the live account in chat; it defaults on after live sign-in
and preserves an explicit Settings opt-out. Custom servers still require opt-in.

# LULS Mileage

A local mileage logbook for Android 10+ and the browser. **No login, account,
backend, subscription or automatic sharing.** Record drives on Android, add or
edit entries, classify business/personal mileage, and export business PDF reports
with each drive's miles, USD/mile rate, reimbursement, parking, tolls and totals.

- [Android APK and browser app](https://luls.lol/apps/#luls-mileage)
- [Open the local browser logbook](https://luls.lol/mileage/)
- [Source and releases](https://github.com/HelloSpaghettiBot/LULS-Mileage)

OpenStreetMap is visible on Home/Map in Android and Map in the browser. Search
addresses and calculate one-way or round-trip road estimates directly through
Photon/komoot and OSRM/FOSSGIS. These public map services need internet; recorded
mileage, manual entries and PDF export do not. No LULS server processes your trips.
GPS address lookup sends only endpoints and can be disabled in Android Settings.

Android SQLite records survive updating the existing debug APK with its existing
signing identity. The browser uses IndexedDB and has an offline app shell after
its first online visit. Each installation has its own library. JSON backups and
CSV export/import are available; PDFs exclude personal drives, private notes and
raw coordinates. Browser backups and Android backups use different formats.

Physical-drive accuracy, background behavior across phone vendors and battery
performance still need owner device testing. See [TESTING.md](TESTING.md) and
[IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md) for actual evidence.

## Development

Source: `/run/media/Luls/SURFACE_DATA/Projects/LULS-Mileage`.
Build/check host: owner's 403 VPS, SSH alias `eo-vps`, directory
`/home/PwrUser/luls-mileage-dev/source`. Work sequentially within
`systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M`.
See [BUILD.md](BUILD.md), [USER_GUIDE.md](USER_GUIDE.md), [PRIVACY.md](PRIVACY.md)
and [docs/MAPS.md](docs/MAPS.md).

The former two-account pilot has been retired at the owner's request. Backend
services, live database/runtime and Mileage API proxy were removed without a
backup. Old APKs require updating. Historical documentation is not evidence of
current functionality; the original brief is retained in `docs/PRODUCT_BRIEF.md`.

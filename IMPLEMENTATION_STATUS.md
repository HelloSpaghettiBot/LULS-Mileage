# Implementation status — 0.2.0

Implemented: local Android/browser libraries; no login, accounts or private API;
direct OSM/Photon/OSRM maps; editable miles, saved employer rates and expenses;
itemized business PDF reports generated locally; CSV/JSON exports; Android
foreground GPS recording; static browser app with cached shell and IndexedDB.

Removed: FastAPI/PostgreSQL backend, account/company UI, sync jobs and server
deployment machinery. VPS Mileage services/database/runtime/proxy were removed
without backups at the owner's direction. Existing local device records and
Android package/signing identity are retained.

Verified: Android compilation/lint and engine tests; 11 browser unit tests and
3 Chromium workflows; live Photon/OSRM responses; retained APK signing certificate.
Native instrumentation was compiled but its emulator run was stopped for immediate
publication. Physical drive accuracy, phone-vendor background behavior, native
live tiles and battery performance still need owner device testing. See TESTING.md.

Published: APK 0.2.0 on LULS and itch.io; static browser app at luls.lol/mileage/.
GitHub source and release are updated with the same signed APK.

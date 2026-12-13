# LULS Mileage

A private mileage logbook for **one mileage user and one invited manager**.
Android records drives locally. The browser manages records and reports. The
company sees synced business-drive details automatically, plus submitted report
snapshots for formal review. Personal drives, raw GPS routes, private notes and
draft reports remain private.

**Development preview, not a production release.** See
[implementation status](IMPLEMENTATION_STATUS.md) and [actual verification](TESTING.md).
Full Android, web and backend source: [GitHub repository](https://github.com/HelloSpaghettiBot/LULS-Mileage).
The original assignment is preserved in [docs/PRODUCT_BRIEF.md](docs/PRODUCT_BRIEF.md).
The owner-approved debug APK is available at [LULS Apps](https://luls.lol/apps/#luls-mileage).
The live pilot dashboard is [luls.lol/mileage](https://luls.lol/mileage/).
Use the separately supplied live user/company credentials; none are in this repository.

| Capability | Android 10+ | Browser/PWA |
|---|---|---|
| Automatic drive state machine | Implemented; physical validation required | Unsupported |
| Screen-locked recording | Native foreground service; device testing required | Unsupported |
| Manual entry, classification, edits, vehicles | Implemented | Implemented |
| Road-mileage calculator, round trips and OSM route maps | Implemented in 0.1.2; owner testing requested | Implemented; owner testing requested |
| Local offline records | SQLite | IndexedDB + cached app shell |
| Optional account sync | User sign-in, explicit Sync now, opt-in Android retry jobs | Launch/focus/reconnection retries |
| CSV/JSON local export | Implemented | Implemented |
| PDF/XLSX business reports | Offline business PDF; XLSX via browser | Implemented API exports |
| Business sharing | Business details shared when synced | Company Business drives view; report approval remains separate |

iPhone users use Safari, optionally Add to Home Screen. Browsers cannot provide
automatic background recording. No iOS application or Apple developer account
is involved. Browser foreground GPS recording remains optional and unimplemented
in this preview; manual entry is available.

## Workspace and quick start

Authoritative source: `/run/media/Luls/SURFACE_DATA/Projects/LULS-Mileage`.
Builds and automated checks run on the owner's 403 VPS (`eo-vps`,
`192.236.168.86`), under `/home/PwrUser/luls-mileage-dev`. No local builds.
The SSH alias is historical and does not authorize work on the retired EO project.

```bash
# From this source directory; do not add real secrets or backups to rsync.
rsync -a --exclude .git --exclude artifacts --exclude node_modules --exclude build \
  --exclude .gradle --exclude .env --exclude .venv ./ eo-vps:/home/PwrUser/luls-mileage-dev/source/
ssh eo-vps
cd ~/luls-mileage-dev/source
systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M bash scripts/check-vps.sh
```

See [map providers and privacy](docs/MAPS.md) for online route calculation.
See [BUILD.md](BUILD.md) for the project-local toolchain, loopback development
commands and signing. See [USER_GUIDE.md](USER_GUIDE.md) for the two-account flow.
Self-hosted staging configuration is provided without installing or enabling it.
There are no mandatory paid APIs, subscriptions, advertising or trip limits.

## Repository

`android/` contains the native application and independently tested Kotlin engine.
`web/` contains React/TypeScript, IndexedDB and the PWA shell. `backend/` contains
FastAPI, SQLAlchemy and Alembic. `contracts/` holds OpenAPI and shared fixtures.
`infra/`, `scripts/`, `tests/` and `docs/` contain staging, tooling and evidence.

Branding starts with `android/app/src/main/res/values/strings.xml`,
`web/index.html`, the web manifest, icon and browser brand component. Runtime-wide
branding configuration is still planned.

# Build and run

All builds/checks run on 403 VPS, not the owner's PC. Work sequentially inside
`systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M`.
Local edits and artifact retrieval stay on SURFACE_DATA. New local downloads,
if needed, belong on the mounted VM AI Downloads drive. Do not use FILES.

## Android

Project-local Corretto JDK 17, Android SDK API 36 / Build Tools 36.0.0, Gradle
9.6.0, AGP 9.5.3, Kotlin/Compose compiler 2.2.10 and Compose BOM 2025.12.01 are
pinned. Official Maven metadata and compatible dependencies were checked on
December 12, 2026. API 37 documentation exists, but the official SDK installer
did not provide that platform in this environment. Current Compose BOM 2026.12.00
requires API 37/37.1 and failed AAR metadata checks. The older Compose set and
Activity Compose 1.12.4 are selected for the usable API 36 baseline.

```bash
python3 ~/luls-mileage-dev/source/scripts/bootstrap-vps.py
export JAVA_HOME=~/luls-mileage-dev/tools/jdk
export ANDROID_HOME=~/luls-mileage-dev/tools/android-sdk
export GRADLE_USER_HOME=~/luls-mileage-dev/tools/gradle-home
export PATH="$JAVA_HOME/bin:$PATH"
cd ~/luls-mileage-dev/source/android
./gradlew :core:test :app:assembleDebug :app:lintDebug --no-daemon
./gradlew :core:replay -Pfixture=../../contracts/fixtures/synthetic-equator.csv --no-daemon
```

Output: `android/app/build/outputs/apk/debug/app-debug.apk` on the VPS.
The development application ID is `lol.luls.mileage.debug`. The future release
ID is `lol.luls.mileage`. A debug APK has a development signing certificate and
is **not signed for production**. Do not lose the future production signing key;
upgrades must retain the same application ID and signing identity. Debug and
release libraries are separate; backup/import migration must be verified before
moving real history into a release build.

`assembleRelease` and `bundleRelease` are available but no owner release key is
configured. Configure signing from a private file/environment outside source,
build, run `apksigner verify`, generate SHA-256 checksums and release notes, and
test an update over the exact prior signed APK before distribution. Do not copy
private signing keys into the repository. No Play Store publication is needed.

Review the current [Android developer verification rules](https://developer.android.com/developer-verification)
for the intended region and distribution path before shipping. Sideloading is
not described as universally unrestricted. No native iOS target exists.

## Backend

On the VPS:

```bash
cd ~/luls-mileage-dev/source
python3 -m venv .venv
.venv/bin/pip install -r backend/requirements.lock
cd backend
../.venv/bin/python -m pytest -q
```

For a private loopback-only development API, generate a random `SESSION_SECRET`
and `BOOTSTRAP_TOKEN` in a private environment outside source. Set
`ENVIRONMENT=development`, `COOKIE_SECURE=false`,
`WEB_ORIGINS=http://127.0.0.1:5173`, and a project-local SQLite `DATABASE_URL`.
Run `../.venv/bin/uvicorn app.main:create_app --factory --host 127.0.0.1 --port 8765 --no-access-log`.
Development mode creates tables; staging/production requires `alembic upgrade head`.
Never run a migration against an existing unrelated database.

## Browser

On the VPS, from `web/`: `npm ci`, `npm run check`, `npm test`, `npm run build`.
`npm run dev` binds loopback and proxies `/api` to loopback port 8765. For private
interactive development, forward ports through SSH; this is not a public deployment.
The built PWA is in `web/dist/`. `VITE_API_URL=/api/v1` is recommended behind
a same-origin HTTPS proxy. An unrelated-site API hostname can break Safari
cookies despite CORS; use the frontend host's `/api` proxy for browser sessions.
Android can use an independently configured HTTPS API hostname.

Browser E2E: `npm run e2e`, with project-owned browser binaries on the VPS.
Real iPhone Safari and physical Android checks still require devices.

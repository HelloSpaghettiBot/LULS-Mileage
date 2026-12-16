# Build and verify

Run builds/checks on the owner's 403 VPS (`eo-vps`), sequentially under
`systemd-run --user --scope -p CPUQuota=100% -p MemoryMax=2500M`.
Source lives at `/home/PwrUser/luls-mileage-dev/source`; local source/artifacts
stay on mounted SURFACE_DATA. Do not use FILES or cap unrelated owner apps.

Android tools live in `/home/PwrUser/luls-mileage-dev/tools`. Set JAVA_HOME to
`tools/jdk`, ANDROID_HOME to `tools/android-sdk`, GRADLE_USER_HOME to
`tools/gradle-home`, and prepend the JDK bin to PATH. From `android`:
`./gradlew :core:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon`.
Gradle uses one worker, 1400 MiB heap and in-process Kotlin compilation.
Preserve the existing debug signing key and `lol.luls.mileage.debug` application
ID for upgrade compatibility. APK: `app/build/outputs/apk/debug/app-debug.apk`.

From `web`: `npm ci`, `npm test`, `npm run build -- --mode live`.
The lockfile is committed. No backend dependencies or API server are required.
For browser checks use the loopback static build server in
`scripts/serve-web.py`; `npm run e2e` uses it automatically. This serves production
files, not a Vite development server. Never expose a development server publicly.
Physical Android road accuracy/battery checks remain separate from compilation,
unit tests and disposable-emulator checks.

The optional download QR builder uses `qrcode` in a dedicated build-tool Python
environment under `tools/`; it has no backend/service or Pillow/reportlab dependency.

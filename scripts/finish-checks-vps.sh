#!/usr/bin/env bash
set -euo pipefail
task_root=/home/PwrUser/luls-mileage-dev
cd "$task_root/source"
export JAVA_HOME="$task_root/tools/jdk"
export ANDROID_HOME="$task_root/tools/android-sdk"
export GRADLE_USER_HOME="$task_root/tools/gradle-home"
export PATH="$JAVA_HOME/bin:$PATH"
export NODE_OPTIONS=--max-old-space-size=768
if [[ "${1:-}" != "--after-android" && "${1:-}" != "--web-only" ]]; then
  cd android
  ./gradlew :app:checkDebugAarMetadata :core:test :app:assembleDebug :app:lintDebug :core:replay --write-locks -Pfixture=../../contracts/fixtures/synthetic-equator.csv --no-daemon > "$task_root/artifacts/android-final.log" 2>&1
  cd ../backend
  ../.venv/bin/python -m pytest -q > "$task_root/artifacts/backend-final.log" 2>&1
  cd ..
fi
bash -n scripts/backup.sh scripts/restore.sh
if [[ "${1:-}" != "--web-only" ]]; then
  python3 scripts/postgres-test.py --backup-drill > "$task_root/artifacts/postgres-final.log" 2>&1
fi
.venv/bin/python scripts/generate-icons.py
cd web
npm run check > "$task_root/artifacts/web-final.log" 2>&1
npm test >> "$task_root/artifacts/web-final.log" 2>&1
npm run build >> "$task_root/artifacts/web-final.log" 2>&1
export PLAYWRIGHT_BROWSERS_PATH="$task_root/tools/playwright"
npm exec playwright install chromium > "$task_root/artifacts/browser-install.log" 2>&1
python3 ../scripts/browser-libs.py >> "$task_root/artifacts/browser-install.log" 2>&1
export LD_LIBRARY_PATH="$task_root/tools/browser-root/usr/lib/x86_64-linux-gnu"
export FONTCONFIG_FILE="$task_root/tools/fonts.conf"
node ../scripts/browser-test.mjs > "$task_root/artifacts/browser-final.log" 2>&1
printf 'All final automated checks passed.\n'

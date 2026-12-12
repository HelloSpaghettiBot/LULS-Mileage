#!/usr/bin/env bash
set -euo pipefail
cd /home/PwrUser/luls-mileage-dev/source
export JAVA_HOME=/home/PwrUser/luls-mileage-dev/tools/jdk
export ANDROID_HOME=/home/PwrUser/luls-mileage-dev/tools/android-sdk
export GRADLE_USER_HOME=/home/PwrUser/luls-mileage-dev/tools/gradle-home
export PATH="$JAVA_HOME/bin:$PATH"
cd android
./gradlew :app:checkDebugAarMetadata :core:test :app:assembleDebug :app:lintDebug --no-daemon
cd ../backend
../.venv/bin/python -m pytest -q
cd ../web
npm run check
npm run build
npm test

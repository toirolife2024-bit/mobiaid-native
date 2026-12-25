#!/usr/bin/env bash
# Android をビルドする（手元の PC・無料）。使い方： build-android.sh [gradle のタスク …]
# 既定：単体テスト・検証用 APK。署名の鍵は扱わない（環境変数で渡したときだけ release に署名する）
set -euo pipefail
cd "$(dirname "$0")/android"
L="${LOCALAPPDATA:-$HOME/AppData/Local}"; L="${L//\\//}/Android"
export JAVA_HOME="${JAVA_HOME:-$(ls -d "$L"/jdk/jdk-17* | head -1)}"
export ANDROID_HOME="${ANDROID_HOME:-$L/Sdk}"
G="${MOBIAID_GRADLE:-$(ls -d "$L"/gradle/gradle-*/bin/gradle | tail -1)}"
[ $# -gt 0 ] || set -- testDebugUnitTest assembleDebug
exec bash "$G" --console=plain --max-workers=4 "$@"

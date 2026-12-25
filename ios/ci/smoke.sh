#!/bin/bash
# ビルド済みのシミュレーター用アプリを起動し、合図の行き来と画面の写真を確かめる（Mac だけ）。使い方：smoke.sh <MOBIAID.app> <端末の番号> <結果を置く場所>
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; id="$2"; out="$3"; mkdir -p "$out"
app="$out/smoke.app"; rm -rf "$app"; cp -R "$1" "$app"
# 写しだけを、このパソコンの中の確認用ページへ向ける。ビルドした元のアプリと設定ファイルは変えない
pb=/usr/libexec/PlistBuddy
"$pb" -c 'Set :MobiaidWebOrigin http://127.0.0.1:8788' "$app/Info.plist"
"$pb" -c 'Add :NSAppTransportSecurity dict' -c 'Add :NSAppTransportSecurity:NSAllowsLocalNetworking bool true' "$app/Info.plist"
rm -f "$out/result.json"
node "$here/smoke.mjs" "$out/result.json" & server=$!
trap 'kill "$server" 2>/dev/null || true; rm -rf "$app"' EXIT
xcrun simctl bootstatus "$id" -b
xcrun simctl install "$id" "$app"
xcrun simctl launch "$id" jp.mobiaid.app
for _ in $(seq 1 60); do [ -s "$out/result.json" ] && break; sleep 1; done
xcrun simctl io "$id" screenshot "$out/screen.png"
[ -s "$out/result.json" ] || { echo "NG 60秒待っても結果が届かない"; exit 1; }
cat "$out/result.json"
node -e 'process.exit(JSON.parse(require("fs").readFileSync(process.argv[1],"utf8")).ok?0:1)' "$out/result.json"

#!/bin/bash
# ビルド済みのシミュレーター用アプリを動かして確かめる（Mac だけ）。使い方：smoke.sh <build-for-testing の出力（Build/Products）> <端末の番号> <結果を置く場所>
# 1. 画面との合図の行き来　2. 実際の操作（通知を押す・つながらないとき）
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; products="$1"; id="$2"; out="$3"; mkdir -p "$out"
app="$products/Debug-iphonesimulator/MOBIAID.app"
# ビルドした物だけを、このパソコンの中の確認用ページへ向ける。設定ファイル（配る物の元）は変えない
pb=/usr/libexec/PlistBuddy
"$pb" -c 'Set :MobiaidWebOrigin http://127.0.0.1:8788' "$app/Info.plist"
"$pb" -c 'Print :NSAppTransportSecurity' "$app/Info.plist" >/dev/null 2>&1 || "$pb" -c 'Add :NSAppTransportSecurity dict' -c 'Add :NSAppTransportSecurity:NSAllowsLocalNetworking bool true' "$app/Info.plist"
codesign --force --sign - "$app"   # 書き換えた分の仮の署名をやり直す（シミュレーター専用）
rm -f "$out/result.json"
node "$here/smoke.mjs" "$out/result.json" "$id" & server=$!
trap 'kill "$server" 2>/dev/null || true' EXIT
xcrun simctl bootstatus "$id" -b
# 新しい端末は起動直後に初期設定が動いて重く、押す・なぞる操作が届かないことがある（2026-12-25 に1台目だけで再現）。落ち着くまで待つ（最大4分）
cores=$(sysctl -n hw.ncpu)
for n in $(seq 1 24); do
  load=$(sysctl -n vm.loadavg | awk "{print \$2}")
  echo "負荷 $load / $cores"
  awk "BEGIN{exit !($load < $cores)}" && [ "$n" -gt 3 ] && break
  sleep 10
done
xcrun simctl install "$id" "$app"
xcrun simctl launch "$id" jp.mobiaid.app
for _ in $(seq 1 60); do [ -s "$out/result.json" ] && break; sleep 1; done
xcrun simctl io "$id" screenshot "$out/screen.png"
[ -s "$out/result.json" ] || { echo "NG 60秒待っても結果が届かない"; exit 1; }
cat "$out/result.json"
node -e 'process.exit(JSON.parse(require("fs").readFileSync(process.argv[1],"utf8")).ok?0:1)' "$out/result.json"
xcrun simctl terminate "$id" jp.mobiaid.app
code=0; again=""; [ "${TIMES:-1}" = 1 ] || again="-test-iterations $TIMES"   # 1回のときは指定できない決まり
xcodebuild test-without-building -xctestrun "$(ls "$products"/MOBIAID-UI*.xctestrun | head -1)" -destination "id=$id" \
  -parallel-testing-enabled NO $again -resultBundlePath "$out/ui.xcresult" > "$out/ui.log" 2>&1 || code=$?
grep -E "error:|^PERMISSION_ASKED|^NOTICE_SHOWN|^TAP_REACHED_APP|Test Case .*(passed|failed)" "$out/ui.log" || true
grep -q '^PERMISSION_ASKED' "$out/ui.log" || { echo 'NG 通知の許可の質問が一度も出ていない'; code=1; }
# 合格のときも残す：端末の側から見た「出した」「押した操作を渡した」の記録
xcrun simctl spawn "$id" log show --last 20m --style compact --predicate 'eventMessage CONTAINS "jp.mobiaid.app" AND (process == "SpringBoard" OR process == "usernotificationsd" OR process == "apsd" OR process == "CoreSimulatorBridge")' > "$out/notice.log" 2>&1 || true
xcrun xcresulttool export attachments --path "$out/ui.xcresult" --output-path "$out/photos" || true
rm -rf "$out/ui.xcresult"
exit "$code"

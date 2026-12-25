# MOBIAID アプリ（iPhone・Android）

モビエイドの Web 画面（https://app.mobiaid-app.com ）を表示し、通知・写真・共有・印刷・画面のロックなど、端末の機能だけを受け持つアプリです。ログインと権限の判断は、すべてサーバーが行います。

| 場所 | 中身 |
|---|---|
| `ios/` | iPhone アプリ（Swift・XcodeGen）。`ci/` はシミュレーターでの確認 |
| `android/` | Android アプリ（Kotlin） |
| `contract/bridge.json` | Web の画面とアプリの約束（合図の名前・通知の行き先など） |
| `scripts/` | 公開してよい内容かの確認、約束どおりかの確認 |

## ビルドと確認

- 確認：`node scripts/check-public.mjs`、`node scripts/check-contract.mjs`
- 送る前の自動確認：最初に1回 `git config core.hooksPath scripts/hooks`。公開できない内容や、匿名でないメールアドレスのコミットは送れません
- Android：`bash build-android.sh`（JDK 17・Android SDK 37・Gradle 9.6）
- iPhone：Mac で `cd ios && xcodegen && open MOBIAID.xcodeproj`。Mac が無いときは GitHub Actions の `ios`

## このリポジトリに入れないもの

鍵・証明書・`google-services.json`・利用者の情報・サーバーの仕様・検証環境の宛先。`scripts/check-public.mjs` に無い種類のファイルは追加できません。画面やサーバーのコードは別の場所で管理しています。

## 権利

Copyright © MOBIAID. All rights reserved. 閲覧のために公開しており、複製・改変・再配布・商標とロゴの使用は許可していません。外部からの変更の提案は受け付けていません。

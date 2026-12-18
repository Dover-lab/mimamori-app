# 見守りアプリ Phase 0（技術検証プロトタイプ）

TikTokやめちゃコミックなど「いつも使うアプリ」の最終利用時刻を、
Android標準の使用状況API（`UsageStatsManager`）で実機から取得できるか検証するための
1画面だけの雛形です。外部APIは使いません。

## できること

- 「使用状況へのアクセス」の許可状態を表示し、未許可なら設定画面へ誘導
- 対象アプリ（TikTok / めちゃコミック / YouTube / LINE）の
  - 最終利用時刻（判定用 = 集計とイベントの新しい方）
  - `lastTimeUsed`（集計データ）
  - 最後に前面に出た時刻と回数（`ACTIVITY_RESUMED` イベント）
  - 前面時間の合計
  を一覧表示
- 過去24時間 / 過去7日間の切り替え、「更新」ボタン、画面復帰時の自動再取得
- 未インストールのアプリでもクラッシュせず「未インストール」と表示

## 開き方・実行方法

実機に入れて試すだけなら Android Studio は不要です。配布された APK を
スマホで開いてインストールしてください。以下は Android Studio で開く場合の手順です。

1. zip を解凍する（zip ファイル自体は Android Studio で開けません）
   - 解凍先は日本語や空白を含まないパスが無難です（例: `C:\dev\MimamoriPhase0`）
2. Android Studio を起動し、Welcome 画面の「Open」を選ぶ
   - 既に何か開いている場合はメニューの「File → Open」
3. 解凍した `MimamoriPhase0` フォルダを選ぶ
   - `settings.gradle.kts` がある階層が正解です。中の `app` フォルダや、
     もう1つ上の親フォルダを選ぶと正しく開けません
   - 「Trust Project?」と聞かれたら「Trust Project」を選ぶ
4. Gradle 同期が終わるまで待つ（初回は数分かかることがあります）
   - Gradle Wrapper（`gradlew` / `gradle-wrapper.jar`）は同梱済みです
   - Android SDK のインストールを求められたら案内に従って入れてください
5. 実機（検証想定: OPPO A79 5G）をUSBデバッグで接続し、実行ボタン（▶）を押す
   - エミュレーターには TikTok 等が入っていないため、検証は実機が前提です
6. アプリの「使用状況アクセスの設定を開く」から、設定画面でこのアプリを許可する
   - OPPO / ColorOS では「設定 → アプリ → 特別なアプリアクセス → 使用状況へのアクセス」
     あたりにあります（表記は機種・OSバージョンで変わります）
7. TikTokとめちゃコミックを開いて閉じたあと、アプリに戻って「更新」を押し、
   「結果をコピー」で結果をコピーして共有できます

## GitHub Codespaces で書く場合

1. GitHubのリポジトリ画面で「Code → Codespaces → Create codespace on main」
2. `.devcontainer/devcontainer.json` の設定で JDK 17 / Gradle 8.9 / Android SDK が入ります
   （初回起動は数分かかります）
3. ターミナルで `./gradlew :app:assembleDebug` を実行すると
   `app/build/outputs/apk/debug/` にデバッグAPKができます
4. APKをダウンロードしてスマホに入れるか、GitHub Actions の
   「Build debug APK」ワークフローの成果物（artifact）から取得してください

Codespacesはブラウザ版VS Codeなので、エミュレーターや実機への直接実行はできません。
コードを書いてAPKをビルドし、実機で試す流れになります。

## Phase 0 の合格条件（実機で確認）

- [ ] TikTokを開いて閉じたあと、「更新」で最終利用時刻がその時刻に更新される
- [ ] めちゃコミックでも同様に更新される
- [ ] 許可を外すと「許可が必要です」と表示され、設定へ誘導できる
- [ ] 対象アプリ未インストールでもクラッシュしない
- [ ] TikTokの実パッケージ名が候補（`com.zhiliaoapp.musically` /
      `com.ss.android.ugc.trill`）のどちらかと一致する（画面のパッケージ表示で確認）

## コード構成

```
app/src/main/
├── AndroidManifest.xml          PACKAGE_USAGE_STATS 宣言と <queries>
└── java/jp/example/mimamori/
    ├── MainActivity.kt          検証画面（UIはコードで組み立て、依存ゼロ）
    ├── UsageStatsRepository.kt  許可確認と使用状況の取得
    └── TargetApps.kt            対象アプリとパッケージ名候補
```

対象アプリを増やすときは `TargetApps.kt` と `AndroidManifest.xml` の
`<queries>` の両方に追加してください（Android 11以降のパッケージ可視性対策）。

## 設計メモ

- `PACKAGE_USAGE_STATS` は通常の許可ダイアログでは取れない特殊権限です。
  設定画面でユーザー自身に許可してもらう導線が必須になります。
- 集計データ（`queryAndAggregateUsageStats`）は時間帯で丸められることがあるため、
  「実際に前面に出た時刻」はイベント（`queryEvents`）と併用しています。
  自動再生の放置と区別する手がかりにもなります。
- Phase 1 では `UsageStatsRepository` を WorkManager の Worker から呼び、
  最終利用時刻とハートビートだけをサーバー（Firebase想定）へ送ります。
  詳細な利用履歴は端末の外へ出さない設計です。
- パッケージ名 `jp.example.mimamori` は仮です。公開する場合は自分のものに変えてください。

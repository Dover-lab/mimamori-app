# mimamori-server（Phase 1 中継サーバー雛形）

Cloudflare Workers で動く小さな中継サーバー。設計は Phase 1 設計メモ参照。

## できること（雛形の範囲）

- `POST /heartbeat` … アプリから最終利用時刻＋ハートビートを受け取り KV に保存（Bearer 認証）
- `POST /line/webhook` … LINE 公式アカウントの友だち追加で、見守る側の userId を保存（署名検証あり）
- Cron（1時間ごと）… 24時間で注意・48時間で強い警告、72時間以降は1日1回まで LINE へ通知
- LINE トークン未設定の間は送信せずログに出す（dry-run）

## テスト

```bash
npm test   # node --test、依存パッケージなし
```

## デプロイ手順（実装時に）

1. Cloudflare アカウントを作成し、`npm i -g wrangler` → `wrangler login`
2. `wrangler kv namespace create MIMAMORI_KV` で出た id を `wrangler.toml` に書く
3. シークレットを登録（リポジトリに書かない）:
   - `wrangler secret put SHARED_SECRET`（アプリと共有する長いランダム文字列）
   - `wrangler secret put LINE_CHANNEL_TOKEN`
   - `wrangler secret put LINE_CHANNEL_SECRET`
4. `wrangler deploy`
5. LINE 公式アカウントの Webhook URL に `https://<worker>/line/webhook` を設定し、自分の LINE で友だち追加する
6. 動作確認は `wrangler.toml` の `ALERT_HOURS="1"`, `STRONG_HOURS="3"`, `TEST_MODE="1"` にして再デプロイし、通知が届くか見る。確認後は 24/48/0 に戻す

## 注意

- LINE のトークンと共有シークレットは公開リポジトリ・APK・チャットに貼らない
- 判定処理は軽く保つ（Workers Free は 1 回あたり CPU 10ms。KV/LINE のネットワーク待ちは数えない）
- 家族へ広げる段階で、共有シークレット方式から端末ごとのトークン発行に変える

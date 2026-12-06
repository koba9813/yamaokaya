# サーバー（フィードバック API / Susutter API）

アプリの開発者側サーバーです。2 つの独立したサービスで構成しています。

| サービス | 役割 | 実装 | 依存 |
| --- | --- | --- | --- |
| フィードバック API（`ramen_feedback_api.py`） | 開発者へのメッセージ・店舗情報の修正申請・管理画面 | Python 3.10+ 標準ライブラリのみ | なし |
| Susutter API（`susutter_api.py`） | ラーメン写真の SNS（パスキー認証・投稿・フィード） | Python 3.10+ | `webauthn`、`Pillow` |

以下、前半がフィードバック API、後半（[Susutter API](#susutter-apiラーメン写真の-sns)）が Susutter の説明です。

## できること

- **メッセージ（スレッド）**: ユーザーは 1 通目を送ったときに匿名のスレッドを作ります。
  以降はスレッドごとのトークンだけで自分のやり取りを読み書きし、開発者の返信をアプリ内で読めます。
  アカウント・メールアドレス・端末固有 ID は扱いません。
- **店舗情報の修正申請**: 「マップにない店舗」「情報の誤り」「閉店」を、メッセージとは別の経路で受け付けます。
  開発者が確認し、`tools/curated/` 経由で同梱データへ反映します。
- **管理画面（`/admin`）**: 開発者はブラウザだけでメッセージの返信・終了と申請の処理ができます。
  CLI と違い、やり取りが LINE のような 2 ペイン（受信箱 + トーク）で見え、申請はカードから
  ワンクリックで「対応済み / 却下」にできます。SSH は不要です。

## API

| メソッド | パス | 内容 |
| --- | --- | --- |
| GET | `/api/v1/health` | 稼働確認 |
| POST | `/api/v1/threads` | スレッド作成（`category` = bug / idea / other、`body`、`app_version`）。`thread_id` と `token` を返す |
| GET | `/api/v1/threads/{id}` | スレッドのやり取り（`Authorization: Bearer <token>`） |
| POST | `/api/v1/threads/{id}/messages` | 追記（Bearer） |
| POST | `/api/v1/shop-reports` | 修正申請（`kind` = new_shop / wrong_info / closed、`shop_name`、`category`、`lat`、`lon`、`comment`） |

`new_shop` は座標必須です。1 分あたりの投稿数は IP ごとに制限しています（既定 12 件）。

### 管理画面の API（`/admin/api/*`）

Cookie（`ramen_admin`）で保護しています。`RAMEN_ADMIN_PASSWORD` が未設定なら管理画面は 404 になります。

| メソッド | パス | 内容 |
| --- | --- | --- |
| GET | `/admin` | 管理画面（`admin_ui.html`） |
| POST | `/admin/api/login` | `password` を照合し、12 時間有効の Cookie を発行 |
| POST | `/admin/api/logout` | Cookie を削除 |
| GET | `/admin/api/threads` | スレッド一覧（最後の発言・件数・終了状態つき） |
| GET | `/admin/api/threads/{id}` | やり取りの全文 |
| POST | `/admin/api/threads/{id}/messages` | 開発者として返信（`body`）。終了済みなら再開する |
| POST | `/admin/api/threads/{id}` | `closed` で終了 / 再開 |
| GET | `/admin/api/reports?status=open｜resolved｜rejected｜all` | 修正申請の一覧 |
| POST | `/admin/api/reports/{id}` | `status` を変更（open / resolved / rejected） |
| GET | `/admin/api/reports.tsv` | 未対応の新規店舗を同梱データ用 TSV でダウンロード |

### 管理画面のパスワード

パスワードはリポジトリに置かず、サーバーの env ファイルだけに書きます（`600`）。

```bash
ssh home 'umask 077 && printf "RAMEN_ADMIN_PASSWORD=%s
" "$(openssl rand -base64 18 | tr -d "/+=")" > ~/.config/ramen-feedback.env'
```

ユニットは `EnvironmentFile=-%h/.config/ramen-feedback.env` を読むので、書き換えたら
`systemctl --user restart ramen-feedback-api` します。ログイン試行は IP ごとに 1 分 10 回までです。

## 配置（自宅サーバー + Cloudflare Tunnel / 現在の運用）

自宅サーバー（`ssh home`）では sudo なしのユーザー systemd で動かしている。

```bash
mkdir -p ~/ramen-feedback ~/.local/share/ramen-feedback
scp server/ramen_feedback_api.py server/admin.py server/admin_ui.html home:~/ramen-feedback/
scp server/ramen-feedback-api.user.service home:~/.config/systemd/user/ramen-feedback-api.service
ssh home 'systemctl --user daemon-reload && systemctl --user enable --now ramen-feedback-api'
```

公開は Cloudflare Tunnel（CLI 管理）。初回だけ `cloudflared tunnel login` で `cert.pem` を取得する。

```bash
cloudflared tunnel create ramen-api
cloudflared tunnel route dns ramen-api ramen-api.haya.win
# ~/.cloudflared/config.yml
#   tunnel: <tunnel-id>
#   credentials-file: /home/<user>/.cloudflared/<tunnel-id>.json
#   ingress:
#     - hostname: ramen-api.haya.win
#       service: http://localhost:8789
#     - service: http_status:404
scp server/cloudflared-ramen-api.user.service home:~/.config/systemd/user/cloudflared-ramen-api.service
ssh home 'systemctl --user enable --now cloudflared-ramen-api'
```

`cert.pem` はアカウント単位の認可情報なので、`~/.cloudflared` は 700、`cert.pem` は 600 にする。

## 配置（Oracle Cloud の例・予備）

```bash
sudo mkdir -p /opt/ramen-feedback /var/lib/ramen-feedback
scp ramen_feedback_api.py admin.py admin_ui.html oracle:/opt/ramen-feedback/
sudo cp ramen-feedback-api.service /etc/systemd/system/
sudo systemctl enable --now ramen-feedback-api
```

Apache のリバースプロキシ（`/etc/apache2/conf-available/ramen-feedback.conf`）:

```apache
ProxyRequests Off
<Location "/ramen-api/">
    ProxyPass "http://127.0.0.1:8789/"
    ProxyPassReverse "http://127.0.0.1:8789/"
    LimitRequestBody 32768
    Require all granted
</Location>
```

```bash
sudo a2enmod proxy proxy_http
sudo a2enconf ramen-feedback
sudo apache2ctl configtest && sudo systemctl reload apache2
```

アプリ側の送信先は `app/build.gradle.kts` の `FEEDBACK_BASE_URL`（既定 `http://129.146.67.111/ramen-api`）。
HTTPS にする場合はドメインを用意し、`BuildConfig` と `res/xml/network_security_config.xml` を差し替えます。

DB は `RAMEN_DB`（既定 `/var/lib/ramen-feedback/feedback.db`）。

## 開発者の作業（ブラウザだけで完結）

`https://<ホスト>/admin` を開き、`RAMEN_ADMIN_PASSWORD` でログインします。

- **メッセージ**: 左の一覧に「返信待ち」「終了」の印が出ます。やり取りを選ぶとトークが開き、
  返信するとアプリ側の吹き出しにそのまま届きます。`Ctrl + Enter` でも送信できます。
- **修正申請**: 未対応 / すべてを切り替えて確認し、「対応済み」「却下」「未対応に戻す」を押します。
  「TSV をダウンロード」で、未対応の新規店舗を同梱データ用の TSV として取得できます。

ダウンロードした TSV は `tools/curated/` に置くと、`tools/fetch_osm_ramen.py` が重複を除いて
同梱データにマージします。

CLI（`admin.py`）はバッチ処理用に残しています。サーバー上で同じ DB を直接読み書きします。

```bash
python3 admin.py threads
python3 admin.py reply <thread_id> "返信内容"
python3 admin.py export --out reports.tsv
```

## Susutter API（ラーメン写真の SNS）

アプリの付属 SNS「Susutter」用の API です。`susutter_api.py` は標準ライブラリ + `webauthn` + `Pillow`
だけで動き、フィードバック API とは別プロセス・別 DB で動きます（既定 `127.0.0.1:8791`）。

- **認証はパスキー（WebAuthn）だけ**。パスワード・メールアドレス・電話番号は扱いません
  - 登録・ログインとも discoverable credential（resident key）+ user verification 必須
  - challenge は DB に 1 回だけ・5 分で失効、attestation は none
  - セッショントークンは `secrets.token_urlsafe(32)` をクライアントへ返し、DB には SHA-256 だけ保存（30 日）
- **閲覧もログイン必須**。フィードも画像も `Authorization: Bearer` が無いと 401 を返します
- **画像はサーバーで 1 回だけ再エンコード**（最大 2048px / JPEG q=90、EXIF を除去）し、480px のサムネイルを作ります
  - 元データは `SUSUTTER_MEDIA`（既定 `~/.local/share/susutter/media/`）に `<id>.jpg` / `<id>_thumb.jpg` として保存
- 1 ユーザーあたりの投稿数は 1 時間・1 日単位で制限しています

### API

| メソッド | パス | 内容 |
| --- | --- | --- |
| GET | `/health` | 稼働確認 |
| GET | `/.well-known/assetlinks.json` | Android のパスキー用 Digital Asset Links |
| POST | `/api/v1/register/options` | 登録用の `session_id` と `publicKey`（CredentialCreationOptions） |
| POST | `/api/v1/register/verify` | attestation を検証し、`token` と `user` を返す |
| POST | `/api/v1/login/options` | ログイン用の `session_id` と `publicKey`（CredentialRequestOptions） |
| POST | `/api/v1/login/verify` | assertion を検証し、`token` と `user` を返す |
| GET | `/api/v1/me` | ログイン中のユーザー |
| GET | `/api/v1/posts?limit=&before=` | フィード（新しい順、`likes` / `liked` / `mine` つき） |
| POST | `/api/v1/posts` | 投稿の作成（`shop_name`、`category`、`caption`、`lat`、`lon`）。`post_id` を返す |
| POST | `/api/v1/posts/{id}/image` | 画像本体（`image/jpeg` か `image/png` を raw で、12MB まで） |
| POST | `/api/v1/posts/{id}/like` | いいね（`likes` を返す） |
| DELETE | `/api/v1/posts/{id}/like` | いいねを取り消す |
| DELETE | `/api/v1/posts/{id}` | 自分の投稿を削除 |
| POST | `/api/v1/logout` | トークンを失効 |
| GET | `/media/{id}.jpg` | 画像本体（Bearer 必須、`private, immutable`） |
| GET | `/media/{id}_thumb.jpg` | サムネイル（Bearer 必須） |

### パスキーの origin と assetlinks（重要）

Android の Credential Manager が作る `clientDataJSON.origin` は、Web のドメインではなく
`android:apk-key-hash:<base64url(sha256(署名証明書))>` です。サーバーは `SUSUTTER_ORIGINS` に
カンマ区切りで複数の origin を許可しています（既定は `https://susutter.haya.win` と debug / release の 2 つ）。

| ビルド | origin |
| --- | --- |
| デバッグ | `android:apk-key-hash:4EDgLHpkKDnXTD1RE5_ib8cC_umM_VGYrpf4tFtxJr8` |
| リリース | `android:apk-key-hash:TEcs1aGGbH4e9M-WqHxrnrZCeohJg_ZuUQEvm1LMuVM` |

`/.well-known/assetlinks.json` は `SUSUTTER_APP_PACKAGE` / `SUSUTTER_APP_CERT_SHA256` から生成します。
debug と release の証明書 SHA-256（コロン区切り）を両方載せておくと、どちらの APK でも登録・ログインできます。
アプリが入れ替わった（署名鍵を変えた）場合は、ここを更新しないとパスキーが動きません。

### 配置（自宅サーバー）

```bash
sudo apt install -y python3-venv        # 未導入なら
ssh home 'mkdir -p ~/susutter ~/.local/share/susutter/media ~/.config'
scp server/susutter_api.py home:~/susutter/
ssh home 'python3 -m venv ~/susutter/venv && ~/susutter/venv/bin/pip install webauthn Pillow'
ssh home 'umask 077 && cat > ~/.config/susutter.env' <<'EOF'
SUSUTTER_DB=/home/<user>/.local/share/susutter/susutter.db
SUSUTTER_MEDIA=/home/<user>/.local/share/susutter/media
SUSUTTER_HOST=127.0.0.1
SUSUTTER_PORT=8791
SUSUTTER_RP_ID=susutter.haya.win
SUSUTTER_ORIGIN=https://susutter.haya.win
SUSUTTER_ORIGINS=https://susutter.haya.win,android:apk-key-hash:...（debug と release）
SUSUTTER_APP_PACKAGE=win.haya.doko
SUSUTTER_APP_CERT_SHA256=<debug の SHA-256>,<release の SHA-256>
EOF
scp server/susutter-api.user.service home:~/.config/systemd/user/susutter-api.service
ssh home 'systemctl --user daemon-reload && systemctl --user enable --now susutter-api'
```

公開は既存のトンネル（`ramen-api`）に ingress を 1 行足すだけです。

```yaml
# ~/.cloudflared/config.yml
ingress:
  - hostname: ramen-api.haya.win
    service: http://localhost:8789
  - hostname: susutter.haya.win
    service: http://localhost:8791
  - service: http_status:404
```

```bash
cloudflared tunnel route dns ramen-api susutter.haya.win
ssh home 'systemctl --user restart cloudflared-ramen-api'
```

アプリ側の接続先は `app/build.gradle.kts` の `SUSUTTER_BASE_URL`（既定 `https://susutter.haya.win`）。
ドメインを変えるときは `SUSUTTER_RP_ID` / `SUSUTTER_ORIGINS` / assetlinks も同時に更新します。

## テスト

```bash
python -m unittest discover -s server/tests -v
```

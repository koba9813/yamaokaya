# フィードバック API（開発者へのメッセージ・店舗情報の修正申請）

アプリから開発者へ直接メッセージを送り、店舗情報の修正申請を受け付けるための小さな API サーバーです。
Python 3.10+ の標準ライブラリだけで動き、追加パッケージは要りません。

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

## テスト

```bash
python -m unittest discover -s server/tests -v
```

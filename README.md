<p align="center">
  <img src="app/src/main/res/drawable/icon.png" width="96" height="96" alt="ラーメンの写真を使った Ramen is Doko? のアプリアイコン">
</p>

<h1 align="center">Ramen is Doko?</h1>

<p align="center">
  <strong>現在地から、最寄りの一杯へ。</strong>
</p>

<p align="center">
  現在地から最寄りのラーメン店までの距離と方角を表示する、フリー・オープンソースの Android アプリです。<br>
  OpenStreetMap 由来の全国 11,000 店舗以上の座標を内蔵し、Google Play Services に依存せずに動作します。位置情報から最寄り店舗を計算し、方位センサーに合わせて方角を示します。
</p>

<p align="center">
  <a href="https://github.com/koba9813/yamaokaya/releases/latest"><img src="https://img.shields.io/github/v/release/koba9813/yamaokaya?label=release" alt="GitHub release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/koba9813/yamaokaya?label=license" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 7.0 以上">
</p>

<p align="center">
  <a href="https://github.com/koba9813/yamaokaya/releases/latest"><strong>最新リリースをダウンロード</strong></a>
  ·
  <a href="#スクリーンショット">スクリーンショット</a>
  ·
  <a href="#開発">開発に参加</a>
</p>

## 目次

- [スクリーンショット](#スクリーンショット)
- [主な機能](#主な機能)
- [インストールと使い方](#インストールと使い方)
- [対応環境と権限](#対応環境と権限)
- [プライバシー](#プライバシー)
- [店舗データと制限](#店舗データと制限)
- [技術構成](#技術構成)
- [プロジェクト構成](#プロジェクト構成)
- [開発](#開発)
- [コントリビュート](#コントリビュート)
- [ライセンス](#ライセンス)

## スクリーンショット

主要な3画面です。画像はダークテーマで撮影しています。

| メイン画面 | Maps | 設定画面 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/main.png" width="240" alt="メイン画面。最寄り店舗までの距離と方角、店舗名、地図で開くボタンを表示"> | <img src="docs/screenshots/maps.png" width="240" alt="Maps 画面。OpenStreetMap の地図に周辺のラーメン店がピンで表示されている"> | <img src="docs/screenshots/settings.png" width="240" alt="設定画面。テーマ、フォント、通知と位置情報の設定を表示"> |
| 最寄り店舗までの距離と方角。上部のアイコンから各画面を開けます。 | 地図を自由に動かせ、表示範囲の店舗にピンが立ちます。 | テーマ、フォント、通知、位置情報の更新間隔を設定できます。 |

## 主な機能

| 機能 | できること |
| --- | --- |
| 最寄り店舗と方角 | 現在地から近い店舗を計算し、店舗名・直線距離・方角を表示します。画面中央のラーメン画像が店舗の方向を指します。 |
| ルート表示 | 端末内の地図アプリ（geo: URI）で店舗の場所を開きます。地図アプリが無い場合はブラウザで開きます。 |
| 近い店舗リスト | メイン画面下部に、現在地から近い順に最大5店舗を横スクロールで表示します。タップで地図アプリが開きます。 |
| Maps（地図） | OpenStreetMap の地図を自由にパン・ズームでき、表示範囲に入っている店舗にだけピンが立ちます。ピンをタップすると店舗名・カテゴリ・距離・方角と地図アプリの導線を表示します。 |
| カテゴリ | 店舗を二郎系 / 家系 / 豚骨 / 味噌 / 塩 / 醤油 / 煮干し / つけ麺 / 油そば / 鶏白湯 / その他に分類し、メイン画面に表示します。Maps ではカテゴリで絞り込めます。 |
| 到着表示 | 店舗から 50m 以内に入ると、表示が「Ramen is Koko」に変わります。 |
| 接近通知 | 店舗の近くで通知します（通知距離は 50/100/200/500m から選択可能）。距離トラッカーを有効にすると、通知バーに最寄り店舗までの距離を表示します。 |
| ホーム画面ウィジェット | 標準（4×2 基本、サイズに応じて small / wide / tall。wide は地図ボタン、tall は近い3店舗）、コンパクト（4×1）、ミニマル（2×2）の3種類があります。 |
| テーマとフォント | ダーク / ライト / レッド（赤・黒・金）の3テーマと、Smart Font UI / 丸ゴシック（Zen Maru Gothic）の2フォントを選べます。 |
| バックアップと復元 | テーマ・フォント・通知などの設定を1つの ZIP に書き出し、別の端末へ引き継げます。共有シートで送ることもできます。 |
| アプリ内アップデート | 起動時または設定画面から最新版を確認し、APK をダウンロードしてインストールできます。新しいバージョンが公開されると通知でもお知らせします（定期チェック）。 |
| 開発者へのメッセージ | 設定の「サポート」から、不具合・アイデア・その他の連絡をアプリ内で送れます。匿名のスレッドで開発者の返信をそのまま読めます（アカウント登録はありません）。 |
| 店舗情報の修正申請 | マップにない店舗・カテゴリの誤り・閉店を、メッセージとは別の経路で申請できます。Maps のピン、近い店舗リスト、設定から送れます。 |
| Information | 使い方・主な機能・権限の説明と、GitHub リポジトリ・店舗データの出典へのリンクをまとめて確認できます。 |

初期設定はダークテーマ / Smart Font UI で、接近通知と距離トラッカーは有効です。判定距離などは[店舗データと制限](#店舗データと制限)にまとめています。

## インストールと使い方

### インストール

APK は [GitHub Releases](https://github.com/koba9813/yamaokaya/releases/latest) で公開しています。

1. 最新リリースの Assets にある APK をダウンロードします。
2. 端末の設定で「提供元不明のアプリ」のインストールを許可します。
3. ダウンロードした APK を開き、インストールします。
4. アプリを起動し、位置情報の利用を許可します。

アプリ内アップデートも GitHub Releases から APK を取得します。初回と同様に「提供元不明のアプリ」の許可を求められる場合があります。

### 基本の使い方

1. 起動して位置情報を許可すると、メイン画面に最寄り店舗までの距離と方角が表示されます。
2. 画面中央のラーメン画像の上側が、店舗の方向を指しています。画像をタップすると別の写真に切り替わります。
3. 店舗から 50m 以内に入ると表示が「Ramen is Koko」に変わります。
4. 「地図で開く」でルートを確認できます。「近い店舗を見る」で近隣の候補を一覧できます。
5. 上部のアイコンから Information と設定を開けます。設定では、テーマ・フォント、接近通知（通知距離 50/100/200/500m）、距離トラッカー、位置情報の更新間隔（5/10/30/60秒）を変更できます。

## 対応環境と権限

### 対応環境

| 項目 | 内容 |
| --- | --- |
| 対応 OS | Android 7.0（API 24）以上 |
| ビルド設定 | targetSdk 35 / compileSdk 35 |
| 表示言語 | 日本語 |
| Google Play Services | 不要 |
| インターネット | アップデート確認と APK ダウンロード（任意） |
| 方位センサー | 回転ベクトルセンサー（方角表示に使用、任意） |

### 権限

| 権限・特別アクセス | 用途 | 必須/任意 |
| --- | --- | --- |
| 位置情報（正確 / おおよそ） | 最寄り店舗までの距離と方角を計算 | 必須 |
| バックグラウンド位置情報 | 距離トラッカーをバックグラウンドで継続利用 | 任意（端末設定） |
| 通知 | 接近通知・距離トラッカー・アップデート通知の表示 | 任意（Android 13 以上は実行時許可） |
| インターネット | アップデート確認・APK ダウンロード | 任意 |
| アプリのインストール | アプリ内アップデート | 任意 |

位置情報を許可しない場合、最寄り店舗の距離と方角は表示できません。おおよその位置情報のみを許可した場合、距離の精度は低下します。

通知を許可しなくても、距離と方角の表示や設定など他の機能は利用できます。バックアップの書き出し・読み込みには SAF を使用するため、ストレージ権限は要求しません。

距離トラッカーはフォアグラウンドサービスとして動作し、通知領域に常時通知を表示します。バックグラウンドでの継続利用には、端末設定で位置情報を「常に許可」にすることが必要な場合があります（Android のバージョンや端末によります）。

## プライバシー

アプリ本体は、位置情報をアプリ独自のサーバーへ送信しません。アカウント登録も不要です。

| データ | 扱い |
| --- | --- |
| 位置情報 | 端末内で最寄り店舗までの距離と方角の計算に使用します。アプリ独自のサーバーへは送信しません。 |
| 店舗データ | アプリ内に静的に収録しています。実行時に外部 API から取得しません。 |
| 地図の表示範囲 | Maps を開いたときだけ、表示範囲のタイルを OpenStreetMap のタイルサーバーから取得します。現在地そのものは送信しません（表示範囲からおおよその地域は分かります）。 |
| 設定 | アプリ専用領域に保存します。Android の自動バックアップは無効です。 |
| 開発者へのメッセージ | 送信した本文とアプリのバージョンだけを、開発者のサーバーへ送ります。アカウント・メールアドレス・端末固有 ID は送りません。スレッドごとの合言葉（トークン）を端末に保存し、それだけで自分のやり取りを読み書きします。 |
| 店舗情報の修正申請 | 申請した店舗名・カテゴリ・座標・コメントを、開発者のサーバーへ送ります。座標は申請対象の店舗位置（「マップにない店舗」では現在地）で、それ以外の用途には使いません。 |
| バックアップ ZIP | ユーザーが選んだ保存先に作成します。共有先もユーザーが選択します。 |
| アカウント | 不要です。 |
| 広告・解析 | 広告 SDK、アクセス解析 SDK、Firebase は使用していません。 |

### ネットワーク通信

| 操作 | 通信・起動先 |
| --- | --- |
| 更新確認・APK ダウンロード | GitHub Releases（API / APK 配布。定期チェックを含む） |
| ルート表示 | 端末内の地図アプリ（geo: URI）またはブラウザで開く |
| 店舗データの出典表示 | openstreetmap.org（Custom Tabs） |
| Maps の地図タイル | OpenStreetMap タイルサーバー（表示範囲のタイル画像のみ。端末内にキャッシュします） |
| 開発者へのメッセージ・店舗情報の修正申請 | 開発者のサーバー（送信したときだけ通信します）。この経路は TLS ではなく HTTP で運用しています（送るのは上記の内容だけで、認証情報や位置情報の履歴は含みません）。 |

ルート表示では店舗の座標を地図アプリに渡します（geo: URI）。現在地をアプリから渡すことはありません。外部サービスを開いた後の情報の扱いは、各サービスの権限とプライバシーポリシーに従います。

## 店舗データと制限

### 店舗データ

- 店舗の座標・名前・カテゴリは [`app/src/main/assets/ramen_shops.tsv`](app/src/main/assets/ramen_shops.tsv) に同梱しています（全国 11,000 店舗以上）。
- データは [OpenStreetMap](https://www.openstreetmap.org/copyright) の `cuisine=ramen` などのタグ、および店名（ラーメン・中華そば・つけ麺 など）から抽出しています。
- 蕎麦・うどん・パスタなどラーメン以外の麺類は、店名と `cuisine` タグから判定して除外しています。
- カテゴリ（二郎系・家系・豚骨・味噌・塩・醤油・煮干し・つけ麺・油そば・鶏白湯・その他）は店名とタグから推定しています。
- アプリから申請された修正（マップにない店舗・誤りの訂正）は、開発者が確認してからデータに反映します。サーバーと管理用 CLI は [`server/`](server/) にあります。
- 抽出は [`tools/fetch_osm_ramen.py`](tools/fetch_osm_ramen.py) で行います。全国取得の取りこぼしは [`tools/add_region_ramen.py`](tools/add_region_ramen.py) で都道府県単位に拾い直します（茨城県と北関東・福島を収録済み）。`tools/curated/*.tsv` に手動キュレーションした店舗を置くと、重複を除いてマージされます。
- データは ODbL 1.0 で提供されます。アプリ本体（コード）は MIT ライセンスです。
- 扱うのは店舗名と座標のみで、営業時間・メニュー・電話番号などの店舗詳細データは保持していません。

### 既知の制限

- **店舗データは静的です。** 新店・閉店・移転は自動反映されません。データの更新はスクリプトの再実行とリリースで行います。
- **網羅性は地域差があります。** OpenStreetMap への登録状況に依存するため、未登録の店舗は表示されません。
- **カテゴリは推定です。** 店名とタグからの推定なので、実際の提供メニューと異なる場合があります。
- **最寄り判定と距離。** 収録店舗の中から常に最寄りを表示します。距離は直線距離で、実際の道のりや所要時間ではありません。
- **方角表示。** 回転ベクトルセンサーを搭載しない端末では、端末の向きに追従した方角表示を利用できません。
- **接近通知。** 接近通知はアプリが位置情報を取得している間に動作します。アプリを終了した状態では、距離トラッカーを有効にした場合に限り、その常時通知が残ります（端末・OS の状態によります）。
- **ウィジェット。** 配色は端末のダークモード設定に追従します（アプリ内のテーマ選択とは独立）。更新は約30分ごと、またはアプリの位置情報更新時で、最後に取得した位置情報に基づきます（OS の制約により遅れる場合があります）。
- **アプリ内アップデート。** GitHub Releases の APK が対象です。異なる署名鍵で署名された APK には上書きできません。
- **アップデート通知。** 新しいバージョンの公開は最大12時間間隔の定期チェックで検知します。通知の許可がない場合や OS の省電力制約がある場合は届かないことがあります。

## 技術構成

| 分類 | 採用技術 |
| --- | --- |
| 言語 | Kotlin 2.0.0（Java 17 ターゲット） |
| UI | Jetpack Compose（BOM 2024.05.00）、Material 3 |
| 位置情報 | Android 標準 LocationManager（GPS / NETWORK_PROVIDER） |
| 方位 | SensorManager（回転ベクトルセンサー） |
| 店舗データ | 同梱 TSV（OpenStreetMap 由来、ODbL 1.0） |
| 非同期処理 | Kotlin Coroutines 1.8.1 |
| 定期処理 | WorkManager 2.9.1（アップデートの定期チェック） |
| ウィジェット | RemoteViews |
| 地図 | osmdroid 6.1.20（OpenStreetMap タイル） |
| 外部ブラウザ | AndroidX Browser（Custom Tabs）1.8.0 |
| データ保存 | SharedPreferences、アプリ専用ストレージ |
| ビルド | Gradle 8.13、AGP 8.7.3、JDK 21 |
| テスト | JUnit 4、Robolectric 4.12.2 |

単一の `MainActivity` 上に Compose で画面を構成し、画面の切り替えは Compose の状態で管理しています。位置情報と方位は `MainViewModel`、店舗検索は `ShopFinder`、永続化は `SharedPreferences` が担当します。データベースや外部バックエンドは使用していません。

## プロジェクト構成

| パス | 役割 |
| --- | --- |
| `app/src/main/java/win/haya/doko/` | Kotlin ソース（画面、位置情報、店舗検索、地図表示、バックアップ、ウィジェット） |
| `app/src/main/assets/ramen_shops.tsv` | 同梱する店舗データ |
| `app/src/main/res/` | レイアウト、画像、フォント、文字列などのリソース |
| `app/src/test/java/win/haya/doko/` | Robolectric を含むユニットテスト |
| `docs/screenshots/` | README 用スクリーンショット |
| `tools/` | 店舗データの生成スクリプトと手動キュレーションデータ |
| `fastlane/metadata/android/` | ストア掲載用メタデータ（ja-JP / en-US） |
| `web/` | PWA 版のソース |
| `app/build.gradle.kts` | アプリ設定、依存関係、署名設定 |

## 開発

### 必要なもの

- JDK 21（動作確認済み。コンパイルターゲットは Java 17）
- Android SDK Platform 35
- Android Studio またはコマンドライン環境
- Gradle 8.13（同梱の Gradle Wrapper を使用）

### ビルド

```bash
git clone https://github.com/koba9813/yamaokaya.git
cd yamaokaya
./gradlew :app:assembleDebug
```

Windows では `gradlew.bat :app:assembleDebug` を使用します。デバッグ APK は `app/build/outputs/apk/debug/app-debug.apk` に出力されます。

`JAVA_HOME` を JDK 21 に向けてください。Android Studio で開く場合は、`local.properties` の `sdk.dir` が Android SDK を指していることを確認してください（Android Studio が自動生成します）。

接続済みの実機へインストールする場合は、`./gradlew :app:installGithubDebug` を実行します。

### Windows での注意

`gradlew.bat` を使用してください。

日本語を含むパスでビルドする場合は、次のように文字コードを指定してください。

```powershell
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8"
```

日本語を含むパスではユニットテストが失敗することがあります。ASCII のみのパスにクローンするか、`subst` で ASCII のドライブを割り当てて実行してください。

### 店舗データの更新

```bash
python tools/fetch_osm_ramen.py
```

Overpass API から日本国内のラーメン店を取得し、`app/src/main/assets/ramen_shops.tsv` を書き換えます。手動で追加・修正したい店舗は `tools/curated/*.tsv`（`緯度<TAB>経度<TAB>店名`）に書くと、OSM のデータと重複を除いてマージされます。

### テスト

```bash
./gradlew :app:testFossDebugUnitTest
```

Robolectric を含むユニットテストが実行されます。店舗検索、位置情報、設定、バックアップ、ウィジェット描画などを対象としています。

### リリースビルド

配布経路ごとに 2 つのフレーバーがあります。

| フレーバー | 用途 | アプリ内アップデート |
| --- | --- | --- |
| `github` | GitHub Releases で配布する APK | あり |
| `foss` | F-Droid がビルドする APK | なし |

リリース APK の署名は環境変数から設定します。値はリポジトリにコミットしないでください。

| 環境変数 | 用途 |
| --- | --- |
| `RELEASE_KEYSTORE_PATH` | キーストアファイルのパス |
| `RELEASE_KEYSTORE_PASSWORD` | キーストアのパスワード |
| `RELEASE_KEY_ALIAS` | キーのエイリアス |
| `RELEASE_KEY_PASSWORD` | キーのパスワード |

4つを設定してから、次のコマンドを実行します。

```bash
./gradlew :app:assembleGithubRelease
```

署名済み APK は `app/build/outputs/apk/github/release/app-github-release.apk` に出力されます。環境変数が揃わない場合、リリース APK は署名されません（出力は `app-github-release-unsigned.apk`）。

F-Droid がビルドする APK は `./gradlew :app:assembleFossRelease` で再現できます
（出力: `app/build/outputs/apk/foss/release/app-foss-release-unsigned.apk`）。詳しくは [`docs/fdroid.md`](docs/fdroid.md) を参照してください。

## コントリビュート

- 不具合報告・機能要望は [GitHub Issues](https://github.com/koba9813/yamaokaya/issues) へお願いします。
- コード変更は [Pull Request](https://github.com/koba9813/yamaokaya/pulls) で受け付けています。UI の改善、不具合修正などを歓迎します。
- 店舗データの追加・修正は [OpenStreetMap](https://www.openstreetmap.org/) への登録がもっとも効果的です。このアプリのデータはそこから生成しています。
- アプリ内の「設定 > サポート」からも Issue を作成できます。
- 変更後は[テスト](#テスト)を実行し、テストが通ることを確認してください。

## ライセンス

アプリのソースコードは [MIT License](LICENSE) で公開されています。

Copyright (c) 2026 Koba_9813

店舗データは OpenStreetMap の contributors によるもので、[ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) で提供されます。

同梱する第三者素材（フォントなど）には、それぞれのライセンスが適用されます。ライセンス全文は
[`app/src/main/assets/licenses/`](app/src/main/assets/licenses/) に、素材ごとの権利者と出典は
[NOTICE.md](NOTICE.md) にまとめています。

### 免責事項

本アプリは特定のラーメン店チェーンの公式アプリではありません。個人が開発した非公式のオープンソースアプリです。店舗名・商標・ロゴなどの権利は、それぞれの権利者に帰属します。

店舗情報の正確性・最新性は保証しません。最新の営業時間・メニュー・臨時休業などは各店舗の公式情報を確認してください。

### クレジット

- 店舗データ: © OpenStreetMap contributors（ODbL 1.0）
- ラーメン画像: Photo by Sagara（Special Thanks）
- フォント: Smart Font UI（IPA Font License 1.0）/ Zen Maru Gothic（SIL Open Font License 1.1）

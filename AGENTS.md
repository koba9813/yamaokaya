# Agent Handoff Notes

## プロジェクト概要

**Ramen is Doko?** は、現在地から最寄りのラーメン店までの距離と方角を表示するフリー・オープンソースの Android アプリです。

- リポジトリ: `https://github.com/koba9813/yamaokaya`（リポジトリ名は旧名のまま）
- ブランチ: `main`
- パッケージ名: `win.haya.doko`（旧バージョンからのアプリ内アップデートを維持するため変更しない）
- 現在のバージョン: `V.beta4.0`（`app/build.gradle.kts` の `versionName`、`versionCode = 10`。F-Droid 対応版）
- 店舗データ: OpenStreetMap 由来の全国 11,246 店舗を `assets/ramen_shops.tsv` に同梱

### V.beta4.0 での方針転換（旧「山岡家 is Doko?」から）

- 特定チェーン専用アプリから、任意のラーメン店を探すアプリへ転換
- 店舗データは静的な手書きリスト（旧 `YamaokayaFinder.kt`、199 店舗）から、OSM 抽出データ（`ShopFinder` + `assets/ramen_shops.tsv`）へ置き換え
- スタンプラリー / 写真ギャラリー / アプリ内カメラ / Instagram 共有 / 山岡家公式アプリ導線は削除（「探す・方角・距離」に集中）
- バックアップは設定（テーマ・フォント・通知）のみに簡素化
- 旧 `ThemeMode.RED` は廃止（ダーク / ライトの 2 つ）。保存キー `"yamaokaya"` は `fromStorageKey` でダークにフォールバックする
- 旧「山岡家」の手書き店舗リストは `tools/curated/yamaokaya.tsv` として残し、OSM データに重複排除してマージ

## 技術スタック

- Kotlin / Jetpack Compose
- Material Design 3（配色テーマはアプリ内で切り替え）
- Android 標準 LocationManager（Google Play Services 非依存）
- minSdk: 24 / targetSdk: 35 / compileSdk: 35
- AGP: 8.7.3 / Kotlin: 2.0.0 / Gradle: 8.13

## 店舗データのパイプライン

- `tools/fetch_osm_ramen.py` が Overpass API から日本国内のラーメン店を取得し、`app/src/main/assets/ramen_shops.tsv` を書き出す
  - 収集条件: `cuisine~ramen|ラーメン`（amenity 不問）、または `amenity=restaurant|fast_food|pub|bar|cafe` かつ店名に `ラーメン|らーめん|らあめん|拉麺|中華そば|支那そば|つけ麺|つけめん|油そば|まぜそば|麺屋|麺処` を含むもの
  - `cuisine=noodle` は使わない（蕎麦・うどん・パスタまで拾ってしまうため）。店名・cuisine から蕎麦/うどん/パスタ等を判定して除外する（`is_non_ramen_shop`）
  - カテゴリ（二郎系 / 家系 / 豚骨 / 味噌 / 塩 / 醤油 / 煮干し / つけ麺 / 油そば / 鶏白湯 / その他）を店名とタグから推定して 4 列目に入れる（`categorize`）
  - 日本のエリア ID `3600382313` を使う。`area["ISO3166-1"="JP"]` 形式はミラーによって 504 になる
  - 出力形式は `緯度<TAB>経度<TAB>店名<TAB>カテゴリ`（緯度の昇順）。`#` 始まりはコメント
  - 全国一括クエリは 1 本 40〜140 秒かかる。公式 `overpass-api.de` は環境により 406/502 を返すため、`maps.mail.ru` のミラーを先頭にしている（1 本が全滅しても他は続行する）
  - 全国一括が 504 になった場合は日本を 4 分割して取り直す（`fetch_elements` / `split_bbox`）
- `tools/add_region_ramen.py` が都道府県単位（Overpass のエリア ID）で取りこぼしを拾い直して既存 TSV に追記する
  - 既定は茨城県 + 栃木県 / 群馬県 / 埼玉県 / 千葉県 / 福島県（`DEFAULT_AREA_IDS`）
  - 既存データと 15m 以内、または同名で 200m 以内の店舗は重複として追加しない
  - `--dry-run` で候補の確認、`--prune` で既存データから蕎麦・うどん・パスタ（洋麺）・そばチェーンを取り除く
  - `--cache FILE` を付けると取得結果を再利用する（ミラーが不安定なときに有効）
  - **注意**: 「製麺所」「麺類」「麺飯」「自家製麺」はラーメン店の店名にも使われるため、除外の根拠にしない
- `tools/normalize_chain_names.py` がチェーン店名を「チェーン名 支店名」に補完する（詳細は「店名のルール」）
  - `--refresh` でキャッシュを捨てて取り直し、`--offline` でキャッシュのみ使う
- `tools/fetch_chain_shops.py` がチェーン店の**公式店舗検索**から店名と座標を取り、同梱データの店名を公式の支店名に直す
  - 対応しているチェーン: 幸楽苑 / 一蘭 / 蒙古タンメン中本 / 神座 / 田所商店 / くるまやラーメン / 魁力屋（`ADAPTERS`）
  - 座標が最も近い同一チェーン店（80m 以内）にだけ店名を反映する。1 つの公式店舗が 2 行に割り当たらないよう**双方向の最近傍**で決める
  - 座標が一致しない店舗は店名を変えない（推測で店名を作らない）。公式サイトの座標が一律にずれているチェーンは
    `SOURCE_OFFSETS`（魁力屋は経度 +0.0026° ≒ 230m）で照合時だけ補正する
  - `--apply` で TSV と `tools/curated/<チェーン名>.tsv` を書き出す。`--chain` で対象を絞れる（複数指定可）
  - **取得マナー**: robots.txt を尊重し、1 ホスト 2 秒間隔の逐次取得（`--delay`）、全レスポンスを `tools/cache/chains/` に
    キャッシュして再取得しない（`--refresh` で破棄）、1 回の実行で `--max-requests`（既定 800）まで
- `tools/curated/*.tsv` に手動キュレーションした店舗を置くと、150m 以内の OSM データを重複として除いてマージされる
- データは ODbL 1.0。アプリ内（Information ページ）と `NOTICE.md` に出典を表示している

## 店名のルール（チェーン店）

チェーン店は**必ず「チェーン名 支店名」の形**で扱う（例: `山岡家 ひたちなか店`）。`山岡家` だけの表示は作らない。

- アプリ側: `ShopNames.normalize`（`ShopNames.kt`）が読み込み時に整える
  - 全角スペース・連続する空白を 1 つの半角スペースにまとめる
  - `山岡家ひたちなか店` のように区切りが無いものは `山岡家 ひたちなか店` にする
  - 支店名と判断できない語（`山岡家らーめん` など）には手を出さない
  - `ShopNames.hasBranch` / `branchOf` で「支店名まで入っているか」を判定する（店舗追加の入力チェックに使う）
- データ側: `tools/normalize_chain_names.py` が同梱 TSV のチェーン店名を補完する
  - 支店名は OSM の `branch` タグ → 住所タグ（`addr:*`）→ 店名に入っている支店名（例: `ラーメンショップ桑山` → `ラーメンショップ 桑山店`）の順で決める
  - **地名からの推測はしない**（実際と違う店名になるため。以前の `PlaceIndex` による補完は廃止）
  - `--apply` で書き換え。取得結果は `tools/cache/` にキャッシュする（git 管理外）。座標の桁数と行の並びは変えない
- 公式の支店名は `tools/fetch_chain_shops.py` で取り込む（上記「店舗データのパイプライン」）。OSM に支店名が無い店舗でも、
  公式リストに同じ座標の店舗があれば公式名になる
- 取得元は設定 >「アプリについて」>「店舗データ／支店名の出典」に表示する（`SettingsPage.kt` の `CHAIN_NAME_SOURCES`）。
  対応チェーンを増やしたらここも追記する
- `tools/fetch_osm_ramen.py` も生成時に `branch` タグから同じ形へ整える。再生成したあとは
  `normalize_chain_names.py --apply` と `fetch_chain_shops.py --apply` を通すと、支店名が揃う
- `CHAIN_NAMES`（Python）と `KNOWN_CHAINS`（Kotlin / `ShopChains.kt`）は同じ並びを保つ

## 実装済み: 店舗検索

- `ShopFinder`（`app/src/main/java/win/haya/doko/ShopFinder.kt`）が assets の TSV を読み込み、`findNearestShops(current, limit)` で近い順に返す。4 列目のカテゴリは `RegisteredShop.category` / `ShopInfo.category` に入る（無いデータは「その他」）
- `findShopsInBounds(bounds, limit, category)` は地図用。`category` を渡すとカテゴリで絞り込む
- 読み込みは `MainViewModel` の `viewModelScope`（Dispatchers.IO）で 1 度だけ実行。`ShopFinder.load()` は冪等
- 返すのは同梱データのみ（端末内に店舗を足す仕組みは廃止した。追加は開発者への申請）
- 距離計算は全店舗走査だが、上位 N 件だけを保持する挿入方式（全店舗ソートを避ける）。方位の計算は返す店舗のみ
- 起動直後などデータ未読み込みのときは検索せず、読み込み完了後に最新の現在地で再計算する
- ウィジェットと距離トラッカーサービスは自前で `ShopFinder.load(context)` を呼ぶ（Activity 無しで起動される場合があるため）

## 実装済み: 店舗の追加（開発者への申請）

同梱データはアプリの更新でしか増えないため、ユーザーが見つけた店舗を**開発者へ申請**できる。
申請は `ShopReportKind.NEW_SHOP` として送り、開発者が確認してから同梱データに反映する
（この端末だけに店舗を足す仕組みは持たない。`LocalShopStore` は廃止）。

- `AddShopPage`（`AddShopPage.kt`）— 店名・カテゴリ・位置・出典リンク・メモを入れて「この内容で申請する」
  - チェーン店は支店名まで入れさせる（`ShopNames.hasBranch` で判定し、足りなければ送らせない）
  - 位置は「現在地」か「地図で選ぶ」（`MapLocationPicker`。画面中央の十字＝`ic_map_crosshair.xml` が選ぶ位置）
  - 「確認できる情報」として**出典リンク（任意）**を促す（Google マップの共有リンク・公式サイト・食べログなど）。
    `http` で始まらない入力はエラーにし、送るときは `comment` の先頭に「出典: <URL>」として入れる
  - 送信に失敗したらその場でやり直せる（店舗は端末に残さない）
  - `MapLocationPicker` は osmdroid 標準の拡大・縮小ボタンを消し（`setBuiltInZoomControls(false)`）、
    下部の「キャンセル / この場所にする」は 1 枚のカードにまとめて視認性を上げている
- 導線: 設定の「店舗を追加」、Maps の**長押し**（その座標を初期値に）
- 店舗情報の修正申請（`ShopReportPage`）は**登録済み店舗のみ**（情報の誤り / 閉店）

## 実装済み: チュートリアル

初回起動と設定から、使い方と必要な権限を案内する。

- `TutorialPage`（`AppScreen.Tutorial`）— **1 ページ 1 テーマのステッパー**（`HorizontalPager`）
  - ページ: 使い方 → 正確な位置情報 → 通知 → 不明なアプリのインストール（GitHub 版のみ）→ まとめ → お気に入りを試す
  - 上部に「n / 全ページ」と `LinearProgressIndicator`、下部に「戻る」と主要ボタン
  - 権限ページの主要ボタンは「許可する」（許可済みなら「次へ」）。位置情報・通知のページだけ
    下に「あとで / 設定を開く」を出す（不明なアプリのインストールは「許可する」だけ。
    進めないときはスワイプで次へ）
  - **許可できたら 600ms 後に自動で次のページへ送る**。送ったページは `autoAdvancedFrom` に記録し、
    戻ってきたときは送り直さない（`scope.launch` で動かして `LaunchedEffect` の再起動に中断されないようにする）
  - それぞれのページに「なぜ必要か」を書き、まとめページで許可状況を一覧する。
    まとめページには「不具合や機能の要望などはメッセージから」の案内も置く
  - **最後のページは「試しにお気に入りの店舗を登録してみよう！」**。近くの店舗を近い順に最大 15 件
    （`viewModel.nearestShops` = `MainViewModel.NEARBY_SHOP_LIMIT`）並べ、行ごとの ☆ で登録・解除できる。
    ☆ の見た目と文言は `FavoriteLookup.contains` で決める。チェーン店は系列店ダイアログを挟む
  - 呼び出し側（`MainScreen`）が `shops` / `favorites`（`viewModel.favoriteLookup`）/ `onFavoriteRequest` を渡す。
    チェーン店の系列店ダイアログは `MainScreen` 側の `favoritePrompt` が上に出る
- 権限の状態は `ON_RESUME` のたびに取り直す（設定画面から戻ったときに追従させる）
- 不明なアプリのインストールは `BuildConfig.SELF_UPDATE_ENABLED`（GitHub 版）のときだけ出す。
  判定と設定画面の起動は `UpdateChecker.canInstallPackages` / `openInstallPermissionSettings`
- 初回起動は `MainScreenBody` の `LaunchedEffect(splashFinished)` で判定し、
  `SettingsRepository.hasSeenTutorial` が false ならスプラッシュ後に開いて既読にする
  （既読フラグは `app_settings` / `tutorial_seen`。バックアップには含めない）
- 設定ホームの先頭グループ「チュートリアル」からいつでも開ける

## 実装済み: テーマ切り替え

- `ThemeMode`（ダーク / ライト）を設定画面から切り替え、`SharedPreferences`（`app_settings` / `theme_mode`）に保存し起動時に復元
- ダーク = 既定。端末の壁紙由来カラー（Android 12+ の dynamic color）を使う
- ライト = 白を基調とした配色（`primary` は `#D71920`）
- 配色は `Color.kt` のトークン → `AppTheme.kt` のカラースキームに集約（`colorSchemeFor(themeMode)`）
- ステータスバー / ナビゲーションバーのアイコン色もテーマに追従（`WindowCompat`）

## 実装済み: フォント切り替え

- `FontMode`（Smart Font UI / 丸ゴシック）を設定画面から切り替え、`SharedPreferences`（`app_settings` / `font_mode`）に保存し起動時に復元
- Smart Font UI = 既定。`res/font/smart_font_ui.otf`。1 ウェイトのみのため太字は合成太字
- 丸ゴシック = `zen_maru_gothic_regular.ttf` / `zen_maru_gothic_bold.ttf`（Zen Maru Gothic）
- フォントは `AppTheme.kt` の `fontFamilyFor` / `typographyFor` に集約し、`RamenTheme(themeMode, fontMode)` でアプリ全体に適用

## 実装済み: メイン画面

- 上部のタイトルは `Ramen is` + 状態（`Doko?` / 距離 / `Koko`）。スプラッシュのタイトルがそのまま上へ移動する
  - スプラッシュとホームで**同じ字面**（`Ramen is` = `displaySmall`、状態 = `displayLarge`）を使い、色は白 → ホームの色へ補間する
  - 状態の文字は距離が出る前（`Doko?`）も出たあと（`X m`）も同じ大きさ（`displayLarge`）。色だけ変える
  - 移動先は `onGloballyPositioned` で実測したホームのタイトルの中心（`homeTitleCenter`）。余白を変えてもずれない
  - 移動中は `titleProgress`（`Animatable`）で位置と色を同時に動かし、終わったら `titleMoved` でホームのタイトルに切り替える
- 上部右側はアイコン 4 つを縦に並べる（**地図 / 開発者へのメッセージ / 情報 / 設定**）
  - メッセージは `AppScreen.Feedback`、情報は `AppScreen.Information`
  - Susutter のボタンは外してある（画面自体は残すが、どこからも開けない）
  - カテゴリチップと「お気に入り優先 / 最寄り優先」チップは廃止
- 店舗から 50m 以内（`KOKO_RADIUS_METERS`）で「Koko」表示と「ここだ！」カードに切り替わる
- 画面中央のラーメン画像は方位センサーに追従して回転し、タップで別の写真に切り替わる
  （画像の上の説明文は置かない。方角の説明はチュートリアル側にだけ書く）
- 店舗名の下は 1 行だけ（カテゴリ ・ 表示の出どころ）。☆ は店舗名の右
- 画面下は「地図で開く」と「近い店舗 N」の 2 つのボタンだけ。近い店舗リスト（最大 15 件、
  `MainViewModel.NEARBY_SHOP_LIMIT`）はボタンで開き、行をタップすると表示がその店舗に切り替わる
  - 手動で選んだあとは「最寄りの店舗に戻す」で自動表示に戻せる
- ルート表示は `geo:0,0?q=lat,lon(label)`。地図アプリが無ければ Google Maps の URL をブラウザで開く

## 実装済み: 画面遷移のアニメーション

- `AppScreen`（`AppScreen.kt`）で開いている画面を表す。`MainScreen` は薄いラッパーで、`MainScreenBody`（旧 `MainScreen`）を常に下に描いたまま `ScreenTransitionHost` で上に重ねる
  - `AnimatedContent` の対象は「重ねる画面 or null（=ホーム）」。開くときは右から `slideInHorizontally` + `fadeIn`、閉じるときは右へ `slideOutHorizontally` + `fadeOut`（320ms / 280ms）
  - 状態は `MainScreen` の `screen: AppScreen` に集約。各画面の `onClose` は `screen = AppScreen.Main`
  - 端末の戻る操作は `BackHandler(enabled = screen !is AppScreen.Main)` で同じアニメーションで閉じる
  - チェーン店のお気に入り確認ダイアログ（`favoritePrompt`）も `MainScreen` 側に置き、`MainScreenBody` には `onFavoriteRequest` で渡す

## 実装済み: お気に入りとホーム表示の切り替え

- `FavoriteStore`（`Favorites.kt`）が `SharedPreferences`（`favorites` / `items`）に保存する。サーバーには送らない
  - チェーン店は `chain` 名で 1 件（系列店をまとめて登録）、個人経営は店名＋座標で 1 件
- チェーン判定は `ShopFinder.chainOf(name)`。`ShopChains.KNOWN_CHAINS` を優先し、当てはまらなければ店名の共通部分（`baseNameOf`）が `MIN_CHAIN_BRANCHES`（3）以上あるかで判定する
  - 「製麺所」「麺類」などはラーメン店名にも使われるため、チェーン判定には使わない
- ホーム画面の表示は `ShopDisplaySource`（`NEAREST` / `FAVORITE` / `MANUAL`）で決まる
  - 手動選択 > お気に入り優先 > 最寄り の順。`MainViewModel.updateDisplayShop` に集約
  - `AppSettings` ではなく `FavoriteStore.isFavoriteFirst`（既定 true）に保存する
  - 切り替えは設定 >「お気に入りを優先」スイッチ（`SettingsPage` の `SettingsHome`）
  - 近い店舗リストのタップは地図アプリではなく `selectShop`（表示の切り替え）。店舗ごとの操作はホームの ☆ と「⋮」メニューに集約
- 系列店の一括登録は、☆を押したときに `AlertDialog` で「系列店すべて / この店舗のみ」を選ばせる（`MainScreen.favoritePrompt`）。
  すでに登録済みなら同じダイアログを「お気に入りから外す」の文言で出す（`FavoriteLookup.contains` で判定）
- `FavoritesPage` はお気に入り一覧（近い系列店の距離つき、削除、ホーム表示への切り替え）

## 実装済み: Maps ページ

- メイン画面右上の地図アイコンから `MapsScreen` を開く（中央のラーメン画像＝矢印は従来どおり）
- **UI 構成**: アプリバーや Scaffold を置かず、地図を全面（`systemBarsPadding` の内側）に敷いて操作系を浮かせる
  - 上段: 丸い戻るボタン＋検索ピル（タップで店名検索に展開し、自動でキーボードを出す。`ShopFinder.searchByName` の結果から選ぶとその店舗へジャンプ）
  - 2 段目: カテゴリのチップ（「すべて」＋ `ShopFinder.getCategories()` ＋「お気に入り」）。1 タップで絞り込み、同じチップをもう一度押すと解除。ボトムシートは廃止
  - 右下: 拡大 / 縮小を 1 つの角丸サーフェスにまとめ、その下に丸い現在地ボタン（追従オン/オフ）
  - 左下: 表示件数・適用中の絞り込み・出典（`© OpenStreetMap contributors`）を 1 枚のカードにまとめる。ローディング中はインジケータ
  - 下部: 選択店舗のカード（店名・カテゴリ・距離・方角、地図アプリ / お気に入り / 地図の中心へ / 情報の誤りを申請、閉じる）
  - 店舗カードの実測高さ（`onSizeChanged`）を右下・左下の bottom padding に反映し、カードに隠れないようにする
  - 範囲内に 0 件のときは案内カード（縮小 or 絞り込み解除）
  - 地図の何も無い所をタップすると店舗カードを閉じる（`MapEventsOverlay` を overlay の先頭に置く）
- 同じ `MapEventsOverlay` の `longPressHelper` で、長押しした座標を初期値に店舗追加（`AppScreen.AddShop`）を開く
- ピンは 18×24dp（`ic_map_pin.xml` / お気に入りは金の星つき `ic_map_pin_favorite.xml`）。**1 本ずつ `mutate()` した Drawable を渡す**（同じ Drawable を共有すると当たり判定の矩形が上書きされてタップできなくなる）
- 現在地は青い点（`ic_map_current_location.xml`）、選択中の店舗は赤いリング（`ic_map_shop_ring.xml`）を Marker で重ねる。osmdroid の `Polygon` は `mOutline` が未初期化のまま `setPoints` すると NPE になるため使わない
- **osmdroid の注意点**: `MapView.onDetach()` を自前で呼ぶと内部の `MapViewRepository` が破棄され、その後の `Marker(mapView)` が NPE になる。`setDestroyMode(false)` を設定したうえで、`DisposableEffect` の破棄時は `onPause()` だけ呼ぶ
- お気に入りの店舗は星つきのピン（`res/drawable/ic_map_pin_favorite.xml`）。判定は `FavoriteLookup`（チェーン名と単店キーの集合）で行い、ピン描画のたびに設定を読み直さない
- osmdroid 6.1.20 で OpenStreetMap のラスタータイル（`TileSourceFactory.MAPNIK`）を表示。自由にパン・ズームできる
- 表示範囲（`MapView.boundingBox`）に入る店舗だけにピンを立てる。`ShopFinder.findShopsInBounds` が緯度で二分探索して経度で絞り、密集時は範囲中心に近い順に最大 250 件
- 地図の移動・ズームは `DelayedMapListener` → `refreshTick` → `LaunchedEffect`（220ms 待ち）でデバウンスしてピンを更新
- ピンのタップで店舗名・距離・方角と「地図アプリで開く」「お気に入り」「修正申請」をカード表示
- 現在地は `Polygon.pointsAsCircle`（半径 30m）の円、選択中の店舗は赤い円（25m）で強調し、選択時は地図をその店舗へ寄せてズーム 16 以上にする
- `FavoriteLookup`（`Favorites.kt`）がお気に入り判定の索引。`MainViewModel.favoriteLookup` 経由で Maps に渡す
- タイルのキャッシュは `cacheDir/osmdroid` に置き、外部ストレージは使わない（`configureOsmdroid`）。User-Agent にアプリ名とリポジトリ URL を設定
- 地図上に「© OpenStreetMap contributors」を常時表示。`ACCESS_NETWORK_STATE` は osmdroid の接続判定用
- 地図タイルを取得するのは Maps を開いている間だけ。現在地そのものは送信されない（README のプライバシー表に明記）
- 地図アプリの起動は `AppUtils.openCoordinatesInMapApp`（`geo:` URI、失敗時のみ Google マップの URL）

## 実装済み: ウィジェットのバリエーション

- 標準（4×2 ベース、サイズに応じて small / wide / tall を自動切替）— `RamenWidgetProvider`
- コンパクト（4×1、店舗名 + 距離を 1 行表示）— `RamenCompactWidgetProvider`
- ミニマル（2×2、距離を大きく表示）— `RamenMinimalWidgetProvider`
- 更新処理は `WidgetUpdater`（`WidgetProviders.kt` 内）に共通化。`updateAllWidgets` は 3 種類すべてを更新する
- レイアウト: `widget_ramen*.xml`（`previewLayout` でウィジェットピッカーにプレビュー表示、Android 12+）
- 配色は端末のダークモード設定に追従（values-night で切り替え）。アプリ内のテーマ選択とは独立
- RemoteViews の制約上、`<View>` などの許可されないクラスを使えない（アクセントバーは背景 drawable 側で描く）
- 店舗データは最大 3 件だけ取得して表示する（`ShopFinder.findNearestShops(current, 3)`）

## 実装済み: データの引き継ぎ（バックアップ）

- 設定を 1 つの ZIP（`manifest.json` / `settings.json`）にまとめ、SAF の `CreateDocument` / `OpenDocument` で保存・復元
- 書き出し後は共有用コピーを `cacheDir/backup_share/` に作成し、共有シートで他端末へ送信可能
- 旧バージョン（写真・スタンプラリー入り、format 1）のバックアップも読み込める。設定以外のエントリーは無視する
- 外部バックアップ由来の値は検証してから保存
  - 位置情報更新間隔は `{5,10,30,60}` 以外なら既定値 10 秒に丸める
  - 接近通知の距離は選択肢以外なら既定値に丸める
  - テーマ・フォントは不明なら `DARK` / `SMART_FONT_UI` にフォールバック
- ZIP 爆弾対策：JSON 8 MB / 読み飛ばすエントリー 32 MB の上限
- 関連ファイル: `BackupManager.kt` / `BackupSection.kt` / `SettingsRepository.kt` / `app/src/test/java/win/haya/doko/BackupManagerTest.kt`

## 実装済み: アプリ内アップデート

GitHub Releases から最新 APK を自動確認し、アプリ内でダウンロード・インストールする機能があります。

- 自動チェック: `MainScreen` 起動時（スプラッシュ後 1.2 秒）。起動時の自動チェックは 6 時間間隔に間引き
- 手動チェック: 設定 →「バージョンと更新」→「確認」から実行可能
- 新しいバージョンがある場合、ダイアログでリリースノートを表示し、「ダウンロードしてインストール」で APK を取得・インストール
- APK ダウンロードに HTTP ステータスとサイズの検証を追加
- 関連ファイル: `UpdateChecker.kt` / `UpdateFlow.kt` / `MainScreen.kt` / `SettingsPage.kt`

## 実装済み: アップデート通知

- WorkManager（`work-runtime-ktx` 2.9.1）で 12 時間ごとに GitHub Releases を定期チェックし、新バージョンがあれば通知（チャンネル「アップデート」）
- 通知済みのバージョンを `SharedPreferences` に記録し、同じバージョンで重複通知しない
- 通知タップでアプリが起動し、即座にアップデートダイアログを表示（`singleTop` + `onNewIntent`）
- 関連ファイル: `UpdateCheckWorker.kt` / `NotificationUtils.kt` / `MainActivity.kt`

## 実装済み: Susutter（ラーメン写真の SNS）

- 付属サービスとして、ラーメン写真を店舗に紐づけて投稿・閲覧する SNS を追加した
- 認証は**パスキー（WebAuthn）のみ**。パスワード・メールアドレス・電話番号は扱わない
- 閲覧もログイン必須（フィードも画像も Bearer 認証）。投稿・フィード・いいね・削除が v1 の範囲（コメント・フォローは無し）
- 画像は端末で大きい写真だけ縮小して raw で送り、サーバーで 1 回だけ再エンコード（最大 2048px / JPEG q=90、EXIF 除去）+ 480px サムネイル
- アプリ側
  - `SusutterApi.kt` — HTTP クライアント（`HttpURLConnection`）。`SUSUTTER_BASE_URL` は `app/build.gradle.kts`
  - `SusutterSession.kt` — Bearer トークンを `EncryptedSharedPreferences`（Keystore）に保存。作れない端末ではメモリ保持のみ（平文保存には落とさない）
  - `SusutterPage.kt` — ログイン / フィード / 投稿（Photo Picker）/ いいね / 削除。画像表示は Coil + OkHttp インターセプタで `Authorization` を付ける
  - **今はどこからも開けない**（ホームの写真アイコンを外した）。`AppScreen.Susutter` と
    `SusutterPage` は残してあるので、戻すときはホーム右上にボタンを 1 つ足すだけでよい
- サーバー側
  - `server/susutter_api.py` — 標準ライブラリ + `webauthn` + `Pillow`。フィードバック API とは別プロセス・別 DB
  - `127.0.0.1:8791` / 公開 `https://susutter.haya.win`（既存トンネル `ramen-api` の ingress に追加）
  - 既存ユニット `susutter-api`（user unit、`EnvironmentFile=~/.config/susutter.env`）
  - DB `~/.local/share/susutter/susutter.db`、画像 `~/.local/share/susutter/media/<id>.jpg` と `<id>_thumb.jpg`
  - 詳細・デプロイ手順は `server/README.md` の「Susutter API」章
- **パスキーで必ずハマる点**: Android の `clientDataJSON.origin` は Web のドメインではなく
  `android:apk-key-hash:<base64url(sha256(署名証明書))>` になる。サーバーの `SUSUTTER_ORIGINS` に
  debug / release の 2 つを入れてある（`4EDgLHp…` = debug、`TEcs1aG…` = release）
  - `https://susutter.haya.win/.well-known/assetlinks.json` に package `win.haya.doko` と
    debug / release の証明書 SHA-256 を両方載せている。署名鍵を変えたらここも更新する
  - RP ID は `susutter.haya.win`。ドメインを変えるときは `SUSUTTER_RP_ID` / `SUSUTTER_ORIGINS` / assetlinks / `SUSUTTER_BASE_URL` を同時に直す
- トークンは `secrets.token_urlsafe(32)` を返し、DB には SHA-256 のみ保存（30 日）。challenge は DB に単回使用・5 分
- テスト: `server/tests/test_susutter.py`（自前のソフト認証器で ES256 を署名し、改ざん・リプレイ・重複・403 まで検証）

## セキュリティ上の決まり

- **認証情報（Bearer）は自分のサーバーにしか付けない**
  - `SusutterApi.mediaUrl` は相対パス（`/media/..`）と同一ホストの https URL だけを受け付ける。
    別ホストの URL を返すと画像取得の `Authorization` がそのまま漏れる
  - 画像ローダ（Coil）のインターセプタも `request.url.host == SusutterApi.baseHost` のときだけヘッダを付ける
  - `FeedbackApi` / `SusutterApi` は `instanceFollowRedirects = false`（30x は失敗扱い）。
    トークン付きリクエストの転送先はクライアントから検証できないため
- **応答はサイズ上限つきで読む**（`readLimited` / `MAX_RESPONSE_BYTES` = 1MB）。壊れた応答でメモリを食い潰さない
- **サーバーが返す ID はパスに埋める前に形を検証する**（`FeedbackApi.THREAD_ID_PATTERN` = `[A-Za-z0-9_-]{1,64}`）
- **アプリ内アップデートの APK は GitHub の配布ホストのみ許可**（`UpdateChecker.ALLOWED_DOWNLOAD_HOSTS`）。
  インストール時の最終防衛は OS の署名検証
- **疑似乱数・比較**: 管理パスワードの照合は SHA-256 同士の `hmac.compare_digest`
  （`compare_digest` は非 ASCII の str を受け付けない）。管理 Cookie は常に `Secure` + `HttpOnly` + `SameSite=Strict`
  （平文で動かす検証時だけ `RAMEN_COOKIE_INSECURE=1`）
- **レート制限のキーは `CF-Connecting-IP` のみ**。`X-Forwarded-For` はクライアントが付けられるので参照しない
- **画像はバイト数と画素数の両方で制限**（`MAX_IMAGE_BYTES` / `MAX_IMAGE_PIXELS` = 30Mpx）。
  バイト数だけだと単色の巨大 PNG ですり抜ける
- **ZIP（バックアップ）はエントリー数・1 エントリーのサイズ・読み飛ばす量のすべてに上限**を置く
- `ACCESS_BACKGROUND_LOCATION` は宣言しない（位置情報は前面サービスの中だけで使う）
- 依存の追加は `server/README.md` の手順に従い、`server/` には秘密情報（`.env` / `*.pem` / DB / 画像）を置かない

## 実装済み: 上級者向け（サーバー接続診断）

- 設定 >「上級者向け」>「サーバーとの接続状況」で、アプリが使うサーバーに繋がるかを確認できる
  - 対象は `ServerTarget`（フィードバック API / Susutter API）で、それぞれ `baseUrl + "/health"` を GET する
  - 表示は 接続の可否（接続OK / エラー）・応答時間 ms・サーバーが返す `status`・最終確認時刻
  - 開いたときに自動で 1 回確認し、「すべて確認する」「再確認」でいつでもやり直せる
- 併せて「この端末」としてアプリのバージョン・配布経路（GitHub / F-Droid）・Susutter のログイン状態・
  Android のバージョン・登録店舗数を表示する
- 送るのは公開の `/health` への GET だけで、位置情報やトークンは含めない（User-Agent のみ）
- 実装: `ServerStatus.kt`（`ServerTarget` / `ServerCheck` / `ServerStatusChecker`）、
  画面は `SettingsPage.kt` の `AdvancedPage`・`ServerStatusCard`・`StatusPill`
- エラーは日本語に丸める（`networkErrorLabel`: 名前解決失敗 / タイムアウト / 接続拒否 / TLS）
- テスト: `ServerStatusTest`（URL の組み立て、summary の文言、`healthDetail` のパース、エラー文言）

## 実装済み: Information ページ

- アプリアイコン・バージョン表示のヒーローカード、主な機能、権限の説明、リンク（GitHub / OpenStreetMap）、このアプリについて のセクション構成
- 店舗データの出典（ODbL 1.0）を明記

## F-Droid 対応（配布準備）

詳細な申請手順は `docs/fdroid.md`。

- 配布経路ごとにプロダクトフレーバーを追加（`app/build.gradle.kts`）
  - `github` — GitHub Releases 配布用。アプリ内アップデートあり、`REQUEST_INSTALL_PACKAGES` あり
  - `foss` — F-Droid 用。アプリ内アップデートなし、`REQUEST_INSTALL_PACKAGES` なし
- `BuildConfig.SELF_UPDATE_ENABLED` で切り替え。`foss` では `UpdateChecker` / `UpdateCheckWorker` / 起動時の自動チェックを無効化し、設定画面には「F-Droid から更新」カードを表示
- `REQUEST_INSTALL_PACKAGES` は `app/src/github/AndroidManifest.xml` にのみ宣言
- フォントのライセンス全文を `app/src/main/assets/licenses/` に同梱（IPA-1.0 / OFL-1.1 / MIT）。素材一覧は `NOTICE.md`
- 店舗データは ODbL 1.0。F-Droid 的には問題ないが、出典表記がアプリ内にあることを維持する
- `fastlane/metadata/android/{en-US,ja-JP}/images/phoneScreenshots/` にスクリーンショットを追加（F-Droid が読み取る）
- **未解決**: ラーメン写真（Photo by Sagara）の再配布ライセンスが未明文化。F-Droid 提出前に許諾取得・差し替えのいずれかが必要
- F-Droid は独自の鍵で再署名するため、GitHub 版とは相互に上書きインストール不可

## ビルド環境の注意点

- デバッグ / リリースとも **JBR 21**（`C:\Users\user\.jdks\jbr-21.0.11`）でビルド・実機動作を確認済み（この環境に JDK 17 は未インストール）
- コマンドラインからビルドする場合:
  ```powershell
  $env:JAVA_HOME = "C:\Users\user\.jdks\jbr-21.0.11"
  $env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8"
  $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
  .\gradlew.bat --no-daemon :app:installGithubDebug
  ```
- ビルドは配布経路ごとのフレーバーに分かれています（`github` = アプリ内アップデートあり / `foss` = F-Droid 向け）。デバッグは `installGithubDebug`、F-Droid 相当は `assembleFossRelease`、GitHub 配布用は `assembleGithubRelease`
- プロジェクトパスに日本語（`開発`）が含まれているため、`-Dfile.encoding=UTF-8` を指定しないと Kotlin コンパイルでパス解決に失敗することがあります
- `buildConfigField` の URL を変えたときは、**Kotlin のインクリメンタルビルドが古い値を残す**ことがあります（`BuildConfig` の文字列は呼び出し側にインライン化されるため）。URL を変えたら `rm -rf app/build/tmp/kotlin-classes` か clean ビルドをしてから確認してください（上級者向けの接続診断はこの値を使うので、古いままだと別のホストを見てしまいます）
- **ユニットテストは日本語パスのままだと全件失敗します**（`sun.jnu.encoding=MS932` のため Gradle のテストワーカーがクラスを解決できず `ClassNotFoundException`）。ASCII パス経由で実行してください:
  ```powershell
  subst Y: "C:\Users\user\開発\yamaokaya"
  cd Y:\
  .\gradlew.bat --no-daemon :app:testFossDebugUnitTest
  ```

### ワイヤレスデバッグ

- 実機 moto g66j 5G（Android 16 / SDK 36）で「ワイヤレスデバッグ」を有効化・ペアリング済み
- 接続は IP・ポートに依存しない mDNS 名で行う:
  ```powershell
  $adb = "C:\Users\user\AppData\Local\Android\Sdk\platform-tools\adb.exe"
  & $adb connect adb-ZY32MCV2Q7-SZtdPX._adb-tls-connect._tcp
  ```
- 繋がらないときは `& $adb mdns services` で `_adb-tls-connect._tcp` のポートを確認し、`& $adb connect 192.168.11.8:<ポート>` で接続する
- adb は mDNS でデバイスを見つけても自動再接続しないため、上記 `adb connect` が必要
- USB とワイヤレスが同時に見えると `more than one device` になるので、`& $adb -s <serial>` か `$env:ANDROID_SERIAL` で指定する

## 主要ファイル構成

### Android アプリ

- `MainActivity.kt` — エントリポイント、SplashScreen、テーマ適用
- `MainScreen.kt` — メイン画面（タイトルアニメーション、方角表示、近い店舗リスト、アップデート自動チェック）
- `MapsScreen.kt` — Maps ページ（osmdroid の OpenStreetMap 地図と店舗ピン）
- `MainViewModel.kt` — 位置情報・方位・設定・店舗検索の ViewModel
- `ShopFinder.kt` — 同梱 TSV の読み込み、追加した店舗のマージ、最寄り店舗計算
- `ShopNames.kt` — チェーン店名のルール（「チェーン名 支店名」への正規化・支店名の判定）
- `AddShopPage.kt` — 店舗の追加申請（開発者へ送る）と地図での位置選択
- `TutorialPage.kt` — 使い方と権限の案内（初回起動・設定から）
- `AppTheme.kt` — `ThemeMode` ごとのカラースキーム、`FontMode` ごとのタイポグラフィ、`RamenTheme`
- `FontMode.kt` / `ThemeMode.kt` / `Color.kt` — フォント・テーマ定義とカラートークン
- `SettingsPage.kt` / `SettingsRepository.kt` — 設定画面と `AppSettings` の永続化
  - ホーム（先頭に「開発者にメッセージ」「店舗を追加」のクイック操作 → 表示 / 通知と位置情報 / データ / アプリ）から
    表示・通知と位置情報・バックアップ・アプリについて の 4 ページへ 1 階層だけ潜る（`SettingsRoute` + `AnimatedContent`）
  - 行は `SettingsRow`（アイコン + 見出し + 補足 + 現在値 + 矢印）と `SettingsGroup` に統一。`SectionTitle` は `BackupSection` と共用
- `BackupManager.kt` / `BackupSection.kt` — 設定のバックアップ書き出し・読み込み
- `AppScreen.kt` — 画面の種類と遷移アニメーション（`ScreenTransitionHost`）
- `Favorites.kt` / `FavoritesPage.kt` / `ShopChains.kt` — お気に入り（保存・一覧・チェーン判定）
- `FeedbackApi.kt` / `FeedbackStore.kt` / `FeedbackPage.kt` / `ShopReportPage.kt` — 開発者へのメッセージと店舗情報の修正申請
  - `FeedbackPage` はメッセンジャー UI。受信箱（プレビュー・未読ドット・返信待ち表示）→ トーク（日付区切り・左右の吹き出し・下端の入力欄）→ 新規作成を 1 画面で切り替える
  - 一覧のプレビューは開いたときに各スレッドを並列取得してメモリに持つ（`lastReadCount` と比較して未読を出す）
  - 送信欄がキーボードに隠れないよう `Scaffold` に `imePadding()`、`MainActivity` に `windowSoftInputMode="adjustResize"`
- `WidgetProviders.kt` — 3 種類のホーム画面ウィジェット（標準 / コンパクト / ミニマル）と共通更新処理 `WidgetUpdater`
- `UpdateChecker.kt` / `UpdateFlow.kt` / `UpdateCheckWorker.kt` — アプリ内アップデートと定期通知
- `NotificationUtils.kt` / `DistanceTrackerService.kt` — 接近通知・距離トラッカー
- `InformationPage.kt` — Information ページ
- `SusutterApi.kt` / `SusutterSession.kt` / `SusutterPage.kt` — Susutter（写真 SNS）の通信・トークン保存・画面
- `FeedbackApi.kt` / `FeedbackPage.kt` / `FeedbackStore.kt` / `ShopReportPage.kt` — 開発者へのメッセージと店舗情報の修正申請
- `LocationUtils.kt` — 距離・方位計算、位置情報と方位センサーの購読
- `AppUtils.kt` — バージョン取得、Custom Tabs、リポジトリ URL
- `Models.kt` — `Coordinates` / `RegisteredShop` / `ShopInfo`

### テスト

- `app/src/test/java/win/haya/doko/` — Robolectric ベースのユニットテスト
  - `ShopFinderTest` — TSV のパース、最寄り検索、同梱データの網羅性（主要都市の近くに店舗がある）
  - `ShopNamesTest` — チェーン店名の正規化（区切りの挿入）と支店名の判定
  - `BackupManagerTest` / `SettingsRepositoryTest` / `LocationUtilsTest`
  - `UpdateCheckWorkerTest` / `UpdateNotificationTest`
  - `WidgetScreenshotTest` — ウィジェット各レイアウト（標準 / コンパクト / ミニマル）を `RemoteViews.apply()` で描画して PNG 出力（`@GraphicsMode(NATIVE)` + `unitTests.isIncludeAndroidResources = true` が必要）

### サーバー

- `server/` — フィードバック API（Python 標準ライブラリのみ、SQLite）と管理 CLI
  - **自宅サーバー（`ssh home`）で運用**: ユーザー systemd `ramen-feedback-api`（127.0.0.1:8789）＋ Cloudflare Tunnel `ramen-api`（`cloudflared-ramen-api`）で `https://ramen-api.haya.win` に公開
    - トンネルは CLI 管理（`~/.cloudflared/cert.pem` と `config.yml`、ingress は `ramen-api.haya.win → http://localhost:8789`）
    - `cert.pem` はアカウント単位の認可情報。取り扱いに注意（自宅鯖の `~/.cloudflared/` は 700/600）
    - Oracle Cloud にも同じ API を一時配置した（systemd `ramen-feedback-api` + Apache `/ramen-api/`）。自宅鯖へ移行済みのため停止してよい
  - アプリ側の送信先は `app/build.gradle.kts` の `FEEDBACK_BASE_URL`（`https://ramen-api.haya.win`。TLS なので平文許可は不要）
  - **管理画面**: `https://ramen-api.haya.win/admin`（`server/admin_ui.html`）。ブラウザだけで返信・終了・申請の処理ができる
    - 認証は `RAMEN_ADMIN_PASSWORD` を鍵にした HMAC Cookie（12 時間）。未設定なら `/admin` は 404
    - パスワードはリポジトリに置かない。自宅鯖の `~/.config/ramen-feedback.env`（600）にあり、ユニットが `EnvironmentFile=-%h/.config/ramen-feedback.env` で読む
    - ローカルの控えはリポジトリ外（開発機のユーザーフォルダー直下の隠しフォルダー）に置く
      値はリポジトリにも AGENTS.md にも書かない
    - 申請は「対応済み / 却下 / 未対応に戻す」と「TSV をダウンロード」（`/admin/api/reports.tsv`）
  - CLI の `admin.py` はバッチ処理用に残している（同じ DB を直接読む）
  - 詳細は `server/README.md`

### データ・スクリプト

- `tools/fetch_osm_ramen.py` — OSM からの店舗データ抽出・TSV 生成
- `tools/fetch_chain_shops.py` — チェーン店の公式店舗検索から支店名を取り込む（`tools/curated/<チェーン名>.tsv` を書き出す）
- `server/susutter_api.py` — Susutter API（パスキー認証・画像の正規化・フィード）
- `server/tests/test_susutter.py` — Susutter API のユニットテスト（ソフト認証器つき）
- `tools/curated/yamaokaya.tsv` — 手動キュレーションした旧・山岡家 199 店舗
- `app/src/main/assets/ramen_shops.tsv` — 同梱店舗データ（生成物）

### Web

- `web/` — PWA 版（Cloudflare Pages 向け）。**未更新**：`web/shops.json` は旧・山岡家データのまま

## README の運用

- `README.md` は**バージョン番号・リリース固有の情報を含めない**、純粋なアプリ紹介として保つ
- 機能の追加・変更・削除を行ったときは、README の「主な機能」「必要な権限」「対応環境」「技術スタック」「店舗データ」を同じ変更内で更新する
- 画面構成やデザインを変えたときは `docs/screenshots/` のスクリーンショットも撮り直す
  - 撮影対象: メイン画面 / 設定画面
  - 端末の実画面を `adb exec-out screencap -p` で取得し、README 用に幅 540px 程度へ縮小して保存する
- リリースノートや変更履歴は README ではなく GitHub Releases に書く

## リリース・署名

- リリース署名は環境変数から読み込みます（`app/build.gradle.kts` 参照）
  - `RELEASE_KEYSTORE_PATH`
  - `RELEASE_KEYSTORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`
- 実際の値はリポジトリ外の `C:\Users\user\.yamaokaya\keystore.properties` に保存済み（keystore: `release.keystore`、alias: `yamaokaya`）
- `.gitignore` で `*.jks` / `*.keystore` / `*.crt` / `*.pem` / `.env` / `*.db` / `server/media/` / `app/release/` を無視しています

### リリース手順（例: V.beta4.0）

1. `app/build.gradle.kts` の `versionCode` / `versionName` を更新（例: `V.beta4.0` / `10`）
2. 署名用の環境変数を設定して `:app:assembleGithubRelease` を実行（出力: `app/build/outputs/apk/github/release/app-github-release.apk`）
3. GitHub Release を作成（タグ `V.beta4.0`、アセット名 `Ramen_beta4.0.apk`）
4. **必ず通常リリースとして公開する**（prerelease / draft は `/releases/latest` から見えず、アプリ内アップデートが反応しない）
5. アプリ内アップデートが動くのは、公開 APK がインストール済みアプリと同じ鍵で署名されている場合のみ
6. README の機能一覧・スクリーンショットが最新の実装と一致しているか確認する
7. F-Droid にも収録されている場合、タグを push すれば自動で取り込まれる（`docs/fdroid.md` 参照）

- 過去のリリース命名: V.beta1.0 Syoyu / V.beta1.1 Miso / V.beta1.2 Shio / V.beta2.0 Karamiso / V.beta3.0 Tokusei Miso / V.beta3.1 / V.beta3.1.1 / V.beta3.2 / V.beta3.3（V.beta3.2 系は取り下げ済み）
- `gh` CLI は未インストール。GitHub API を叩く場合は Windows 資格情報マネージャーのトークンを使用（`"protocol=https\`nhost=github.com\`n" | git credential fill`）

## 既知の課題・次のステップ候補

- [x] OSM 由来の店舗データ同梱（全国 15,000 店舗以上）とパイプライン整備
- [x] スタンプラリー / 写真ギャラリー / カメラ / Instagram 共有の削除
- [x] テーマ・ウィジェット・リソースの改名（山岡家 → レッド / Ramen）
- [x] fastlane メタデータ（`title.txt` / `short_description.txt` / `full_description.txt` / `changelogs/10.txt`）の Ramen is Doko? 向け更新
- [x] スクリーンショットの撮り直し（`docs/screenshots/` の main / maps / settings / tutorial と、`fastlane/.../phoneScreenshots/1〜4.png` を現在の UI で撮り直した）
- [ ] デバッグ APK は署名が異なるため実機の既存アプリに上書きできない（スクリーンショット撮影時は要アンインストールの確認）
- [ ] Web 版（`web/`）の店舗データと名称の更新
- [ ] ラーメン画像（Photo by Sagara）の再配布ライセンス確定（F-Droid 提出の必須条件）
- [ ] fdroiddata へのマージリクエスト作成（`docs/fdroid.md` の手順、GitLab アカウントが必要）
- [ ] ウィジェット 3 種類の実機確認（配置・サイズ変化・更新）
- [ ] 「このバージョンをスキップ」機能の追加
- [x] Maps ページ（OpenStreetMap タイル + 店舗ピン、パン・ズーム自由）
- [x] ピンのタップで店舗カードが出ることの実機確認（moto g66j 5G で確認）
- [ ] 店舗データのフィールド拡張（都道府県・営業時間など）と絞り込み UI
- [ ] チェーン店の支店名は `tools/fetch_chain_shops.py` の対応分（幸楽苑 / 一蘭 / 中本 / 神座 / 田所商店 / くるまや / 魁力屋）を公式名に置き換え済み。
      残り（天下一品・丸源ラーメン・来来亭・一風堂・ラーメンショップ・大勝軒など）は公式サイトが座標を返さない（住所のみ / JS 生成 / 取得拒否）ため未対応。
      公式名にしたい店舗は `tools/curated/` に追記する
- [x] 店舗追加画面の実機確認（現在地 / 地図で選ぶ / 出典リンク / 送信）
- [ ] バックアップ機能の実機動作確認（設定の書き出し・読み込み・共有）
- [ ] Susutter の実機確認（パスキー登録 → 投稿 → フィード → いいね → 削除）。**画面は今どこからも開けないので、戻してから行う**。検証時はスマホの Wi-Fi が切れていると `UnknownHostException` になるだけなので、まず通信を有効にする
- [ ] Susutter のリリースビルド確認（release の assetlinks は登録済みだが、実際にリリース APK での登録は未検証）

## ユーザー情報

- GitHub: `koba9813`
- ローカル Git ユーザー: `koba9813` / Hayahitokoba@gmail.com

## 備考

- ユーザーは比較的カジュアルな指示を好みます
- コミットメッセージは日本語（1行目に要約、本文に変更点の箇条書き）
- 大きな変更を行う前に、現状の把握と簡潔な方針確認が推奨されます
- 実機: moto g66j 5G（adb: `C:\Users\user\AppData\Local\Android\Sdk\platform-tools\adb.exe`）
- スクリーンショットは `cmd /c "adb exec-out screencap -p > file.png"`（PowerShell の `>` はバイナリを壊すため）
- UI 操作の自動化は `adb shell uiautomator dump` + `input tap` が確実（座標は 1080x2400 の実ピクセル）

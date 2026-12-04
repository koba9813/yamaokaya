# サードパーティ素材・ライセンス

このリポジトリには、MIT License で公開しているソースコード以外に、以下の第三者素材が含まれます。
アプリに同梱されるライセンス全文は `app/src/main/assets/licenses/` にあります。

## フォント

| ファイル | 名称 | 権利者 | ライセンス |
| --- | --- | --- | --- |
| `app/src/main/res/font/smart_font_ui.otf` | スマートフォント UI (Smart Font UI) | Flop Design / IPAex ゴシック由来（© IPA） | [IPA Font License 1.0](app/src/main/assets/licenses/IPA-1.0.txt) |
| `app/src/main/res/font/zen_maru_gothic_regular.ttf` | Zen Maru Gothic | © 2021 The Zen Maru Gothic Project Authors | [SIL Open Font License 1.1](app/src/main/assets/licenses/OFL-1.1.txt) |
| `app/src/main/res/font/zen_maru_gothic_bold.ttf` | Zen Maru Gothic Bold | © 2021 The Zen Maru Gothic Project Authors | [SIL Open Font License 1.1](app/src/main/assets/licenses/OFL-1.1.txt) |

## 画像

| ファイル | 内容 | 権利者・出典 |
| --- | --- | --- |
| `app/src/main/res/drawable/icon.png` | アプリアイコン（ラーメンの写真） | Photo by Sagara |
| `app/src/main/res/drawable/{ramen,gyoza,miso,shio,tokusei_miso,kara_miso}.png` | メイン画面のラーメン画像 | Photo by Sagara |
| `app/src/main/res/drawable/ic_launcher_foreground.xml` / `ic_launcher_background.xml` | アダプティブアイコンの前景・背景 | 本プロジェクト |

画像は本プロジェクトのために提供されたものです。写真の再配布条件は F-Droid への提出前に確定させます
（詳細は `docs/fdroid.md` を参照）。

## 店舗データ

| ファイル | 内容 | ライセンス |
| --- | --- | --- |
| `app/src/main/assets/ramen_shops.tsv` | 全国のラーメン店の店名と座標 | © OpenStreetMap contributors / [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) |
| `tools/curated/*.tsv` | 手動キュレーションした店舗データ | 本プロジェクト（MIT） |

店舗データは OpenStreetMap から `tools/fetch_osm_ramen.py` で抽出しています。ODbL 1.0 に基づき、
出典（© OpenStreetMap contributors）とライセンスへのリンクをアプリ内の Information ページと
このファイルに表示しています。データを改変して再配布する場合は、同じく ODbL 1.0 で提供してください。

## ライブラリ

| ライブラリ | 用途 | 権利者 | ライセンス |
| --- | --- | --- | --- |
| [osmdroid](https://github.com/osmdroid/osmdroid) | 地図表示（OpenStreetMap タイル） | osmdroid contributors | [Apache License 2.0](app/src/main/assets/licenses/Apache-2.0.txt) |

地図タイルは OpenStreetMap のタイルサーバー（tile.openstreetmap.org）から取得し、
地図上に「© OpenStreetMap contributors」を表示しています。タイルの利用条件は
[OpenStreetMap Foundation のタイル利用ポリシー](https://operations.osmfoundation.org/policies/tiles/) に従います。

## 商標

「山岡家」をはじめとする店舗名・商標・ロゴの権利は、それぞれの権利者に帰属します。
本アプリは特定のチェーンの公式アプリではなく、個人が開発した非公式のオープンソースアプリです。

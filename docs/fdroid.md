# F-Droid 公開手順

F-Droid は FOSS のみを収録するリポジトリです。このアプリは MIT ライセンスで、
Google Play Services / Firebase などのプロプライエタリな依存もないため、収録の前提を満たしています。
このドキュメントは、リポジトリ側の準備と fdroiddata への申請手順をまとめたものです。

## 1. リポジトリ側の準備（完了済み）

### ビルドフレーバー

配布経路ごとに 2 つのフレーバーを用意しています（`app/build.gradle.kts`）。

| フレーバー | 用途 | アプリ内アップデート | `REQUEST_INSTALL_PACKAGES` |
| --- | --- | --- | --- |
| `github` | GitHub Releases 配布（従来どおり） | あり | あり |
| `foss` | F-Droid 配布 | なし（無効化） | なし |

- `BuildConfig.SELF_UPDATE_ENABLED` で切り替え、`foss` では
  `UpdateChecker` / `UpdateCheckWorker` / 起動時の自動チェック / 設定画面の更新カードを無効化します
- `REQUEST_INSTALL_PACKAGES` は `app/src/github/AndroidManifest.xml` にのみ宣言しています
- 設定画面には「F-Droid から更新してください」という案内カードを表示します

ビルド:

```bash
# F-Droid がビルドするもの（署名なし）
./gradlew :app:assembleFossRelease
# 出力: app/build/outputs/apk/foss/release/app-foss-release-unsigned.apk

# GitHub Releases 配布用（署名は環境変数から）
./gradlew :app:assembleGithubRelease
# 出力: app/build/outputs/apk/github/release/app-github-release.apk
```

### ライセンス

F-Droid は「同梱する全アセットに再配布可能なライセンスがあること」を要求します。

- フォント: `app/src/main/assets/licenses/IPA-1.0.txt`（Smart Font UI）/
  `OFL-1.1.txt`（Zen Maru Gothic）
- アプリ本体: `app/src/main/assets/licenses/MIT.txt`
- 素材の一覧: `NOTICE.md`

### fastlane メタデータ

F-Droid は `fastlane/metadata/android/<locale>/` から説明文とスクリーンショットを読み取ります。

- `full_description.txt` / `short_description.txt` / `title.txt`
- `images/phoneScreenshots/1.png` 〜 `2.png`（メイン画面 / 設定画面）
  ※ V.beta4.0 でスタンプラリー・ギャラリーを削除したため、3.png / 4.png は削除済み。
  1.png / 2.png は旧「Yamaokaya is Doko?」時代の画面なので、撮り直しが必要。

## 2. 申請前の残タスク

**ラーメン写真の再配布ライセンス（必須）**

`app/src/main/res/drawable/` のラーメン写真（`icon.png`, `ramen.png`, `miso.png`,
`shio.png`, `tokusei_miso.png`, `kara_miso.png`）は "Photo by Sagara" として提供されていますが、
ライセンスが明文化されていません。F-Droid の Inclusion Policy は
「全アセットに有効な法的ライセンスがあるか、パブリックドメインであること」を求めます。
次のいずれかで解消してください。

1. 撮影者から再配布の許諾を得て、`CC BY 4.0` などのライセンスを `NOTICE.md` に明記する
2. 自分で撮影した写真に差し替える
3. `foss` フレーバーだけ別の画像（自作物）に差し替える

**商標**

V.beta4.0 でアプリ名から特定チェーン名を外したため、名称については解消済みです。
アイコンはラーメンの写真で、特定チェーンのロゴは含みません。店舗名は OpenStreetMap の
データをそのまま表示するため、各店舗の名称・商標は権利者に帰属します。

**店舗データのライセンス**

同梱する `app/src/main/assets/ramen_shops.tsv` は OpenStreetMap 由来で ODbL 1.0 です。
F-Droid 上は問題ありませんが、出典表示（Information ページと `NOTICE.md`）を維持してください。

**Google マップ（任意）**

ルート表示は `https://www.google.com/maps/dir/?api=1&destination=...` を開くため、
F-Droid で `NonFreeNet`（非自由なネットワークサービスへの依存）と判定される可能性があります。
これは収録拒否ではなく警告ラベルですが、避けたい場合は `geo:0,0?q=緯度,経度(店舗名)` の
Intent に変更すると、端末に入っている任意の地図アプリで開けるようになります。

## 3. 申請手順

1. `app/build.gradle.kts` の `versionCode` / `versionName` を確定する
2. そのコミットにタグを付けて push する

   ```bash
   git tag -a V.beta3.3 -m "V.beta3.3"
   git push origin V.beta3.3
   ```

   F-Droid はタグのソースをビルドします。**タグを打った後にソースを書き換えないでください。**

3. [GitLab.com](https://gitlab.com/) のアカウントを作成し、
   [fdroiddata](https://gitlab.com/fdroid/fdroiddata) を fork する
4. fork したリポジトリで `metadata/win.haya.doko.yml` を作成する

   ```yaml
   Categories:
     - Navigation
   License: MIT
   AuthorName: koba9813
   AuthorEmail: Hayahitokoba@gmail.com
   AuthorWebSite: https://github.com/koba9813
   WebSite: https://github.com/koba9813/yamaokaya
   SourceCode: https://github.com/koba9813/yamaokaya
   IssueTracker: https://github.com/koba9813/yamaokaya/issues
   Changelog: https://github.com/koba9813/yamaokaya/releases

   RepoType: git
   Repo: https://github.com/koba9813/yamaokaya

   Builds:
     - versionName: V.beta3.3
       versionCode: 9
       commit: V.beta3.3
       gradle:
         - :app:assembleFossRelease
       output: app/build/outputs/apk/foss/release/app-foss-release-unsigned.apk

   AutoUpdateMode: Version
   UpdateCheckMode: Tags
   CurrentVersion: V.beta3.3
   CurrentVersionCode: 9

   MaintainerNotes: |-
     アプリ内アップデートは foss フレーバーでは無効化されています
     （BuildConfig.SELF_UPDATE_ENABLED=false / REQUEST_INSTALL_PACKAGES なし）。
     ルート表示は標準の geo / 地図 Intent で外部アプリを開くだけで、
     アプリ自身が非自由なサービスへ接続することはありません。
   ```

5. `metadata/win.haya.doko.yml` を追加したブランチから、`fdroid/fdroiddata` の `master` 宛に
   マージリクエストを作成する。テンプレートに従って以下を記載する
   - アプリ名 / パッケージ名 / ライセンス
   - ビルドが通ること（`fdroid build --server win.haya.doko` はレビュアーが実行）
   - スクリーンショットと説明文は fastlane メタデータから取得されること
6. レビュー指摘（ライセンス・アセット・権限の説明など）に対応する

## 4. 公開後の運用

- F-Droid は **F-Droid の鍵で APK を再署名**します。GitHub Releases 版とは署名が異なるため、
  相互に上書きインストールはできません（切り替える場合はアンインストールが必要）
- 新しいバージョンを出すときは、`versionCode` を上げてタグを push すれば
  `AutoUpdateMode: Version` により自動で取り込まれます
- タグの命名は `V.beta3.3` のように `V` + `versionName` と一致させてください
- アプリ内アップデート（`github` フレーバー）は F-Droid 版には入りません

## 5. 参考

- [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/)
- [Anti-Features](https://f-droid.org/docs/Anti-Features/)
- [メタデータの書式](https://f-droid.org/docs/Build_Metadata_Reference/)
- [Merge Request の作り方](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)

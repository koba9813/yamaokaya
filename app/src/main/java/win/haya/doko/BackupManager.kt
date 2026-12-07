package win.haya.doko

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * バックアップファイル（ZIP）の形式バージョン。
 * 読み込み時はこれ以下であることを確認する。
 */
internal const val BACKUP_FORMAT_VERSION = 2

/** バックアップファイルの MIME タイプ。 */
internal const val BACKUP_MIME_TYPE = "application/zip"

private const val APP_PACKAGE_NAME = "win.haya.doko"
private const val ENTRY_MANIFEST = "manifest.json"
private const val ENTRY_SETTINGS = "settings.json"

/** バックアップ読み込み時のサイズ上限（壊れたファイル・ZIP 爆弾対策）。 */
private const val MAX_JSON_ENTRY_BYTES = 8 * 1024 * 1024

/** 読み飛ばすエントリーの上限。 */
private const val MAX_SKIPPED_ENTRY_BYTES = 32 * 1024 * 1024

/** 読み込むエントリー数の上限（大量の空エントリーで時間を消費させないため）。 */
private const val MAX_ENTRIES = 64

/** 上限を超えるデータを含む ZIP を読み込んだときのメッセージ。 */
private const val BROKEN_BACKUP_MESSAGE = "バックアップファイルに不正なデータが含まれています"

/** バックアップの概要。読み込み前の内容確認にも使う。 */
internal data class BackupManifest(
    val formatVersion: Int,
    val appVersion: String,
    val exportedAtMillis: Long
)

/** 読み込み結果。 */
internal data class BackupImportResult(
    /** バックアップから読み取った設定。設定が含まれない・不正な場合は null。 */
    val importedSettings: AppSettings?
)

/**
 * 設定を 1 つの ZIP ファイルへ書き出し／読み込みする。
 *
 * サーバーは使わず、保存先は端末の保存先選択（SAF）でユーザーが指定する。
 * 書き出したファイルは SD カード・USB・クラウド・共有機能などで自由に別端末へ移せる。
 *
 * ZIP の中身:
 * ```
 * manifest.json  形式バージョン・アプリ版・作成日時
 * settings.json  テーマ・フォント・通知設定・位置情報の更新間隔
 * ```
 *
 * 旧バージョン（写真・スタンプラリーを含んでいた形式）のバックアップも読めるが、
 * 設定以外のエントリーは無視する。
 */
internal object BackupManager {

    /** 保存先選択ダイアログに出す既定のファイル名。 */
    fun suggestedFileName(nowMillis: Long = System.currentTimeMillis()): String =
        "Ramen_backup_${format("yyyyMMdd_HHmm", nowMillis)}.zip"

    /** バックアップの作成日時の表示用。 */
    fun formatExportedAt(manifest: BackupManifest): String =
        format("yyyy/MM/dd HH:mm", manifest.exportedAtMillis)

    /** SimpleDateFormat はスレッドセーフではないため、呼び出しごとに作る。 */
    private fun format(pattern: String, millis: Long): String =
        SimpleDateFormat(pattern, Locale.JAPAN).format(Date(millis))

    /** 設定を [target] へ書き出す。 */
    suspend fun export(
        context: Context,
        target: Uri,
        settings: AppSettings
    ): BackupManifest = withContext(Dispatchers.IO) {
        val manifest = BackupManifest(
            formatVersion = BACKUP_FORMAT_VERSION,
            appVersion = getAppVersionName(context),
            exportedAtMillis = System.currentTimeMillis()
        )

        val output = context.contentResolver.openOutputStream(target)
            ?: throw IllegalStateException("保存先を開けませんでした")
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            zip.writeJsonEntry(ENTRY_MANIFEST, manifestToJson(manifest))
            zip.writeJsonEntry(ENTRY_SETTINGS, settingsToJson(settings))
        }
        manifest
    }

    /** 読み込み前の内容確認用に、ZIP の manifest.json だけを読む。 */
    suspend fun readManifest(context: Context, source: Uri): BackupManifest =
        withContext(Dispatchers.IO) {
            openZip(context, source) { zip ->
                var entry = zip.nextEntry
                var entryCount = 0
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        throw IllegalStateException(BROKEN_BACKUP_MESSAGE)
                    }
                    if (entry.name.replace('\\', '/') == ENTRY_MANIFEST) {
                        return@openZip parseManifest(zip.readTextEntry(MAX_JSON_ENTRY_BYTES))
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
                throw IllegalStateException("バックアップファイルではありません（manifest.json が見つかりません）")
            }
        }

    /** バックアップから設定を読み込む。現在の設定は呼び出し側で置き換える。 */
    suspend fun import(context: Context, source: Uri): BackupImportResult =
        withContext(Dispatchers.IO) {
            var manifest: BackupManifest? = null
            var settings: AppSettings? = null

            openZip(context, source) { zip ->
                var entry = zip.nextEntry
                var entryCount = 0
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        throw IllegalStateException(BROKEN_BACKUP_MESSAGE)
                    }
                    when (entry.name.replace('\\', '/')) {
                        ENTRY_MANIFEST ->
                            manifest = parseManifest(zip.readTextEntry(MAX_JSON_ENTRY_BYTES))

                        ENTRY_SETTINGS ->
                            settings = parseSettings(zip.readTextEntry(MAX_JSON_ENTRY_BYTES))

                        else -> zip.skipEntryCapped(MAX_SKIPPED_ENTRY_BYTES)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val parsed = manifest
                ?: throw IllegalStateException("バックアップファイルではありません（manifest.json が見つかりません）")
            if (parsed.formatVersion > BACKUP_FORMAT_VERSION) {
                throw IllegalStateException(
                    "新しい形式のバックアップです。アプリを最新版に更新してから読み込んでください"
                )
            }

            BackupImportResult(importedSettings = settings)
        }

    /** 書き出したバックアップを他の端末へ送れるように、共有用のコピーを作って URI を返す。 */
    fun prepareShareCopy(context: Context, source: Uri, fileName: String): Uri {
        val shareDir = File(context.cacheDir, "backup_share").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(shareDir, fileName)
        context.contentResolver.openInputStream(source)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("共有用のコピーを作成できませんでした")

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private inline fun <T> openZip(context: Context, source: Uri, block: (ZipInputStream) -> T): T {
        val input = context.contentResolver.openInputStream(source)
            ?: throw IllegalStateException("ファイルを開けませんでした")
        return ZipInputStream(BufferedInputStream(input)).use { zip -> block(zip) }
    }

    /** 使わないエントリーを上限付きで読み飛ばす（過大なデータでの時間消費を防ぐ）。 */
    private fun ZipInputStream.skipEntryCapped(limitBytes: Int) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            if (total > limitBytes) {
                throw IllegalStateException(BROKEN_BACKUP_MESSAGE)
            }
        }
    }

    private fun ZipInputStream.readTextEntry(limitBytes: Int): String =
        readBytesCapped(limitBytes).toString(Charsets.UTF_8)

    /** 1 エントリーを上限付きで読み込む（過大なデータでメモリを食い潰さないため）。 */
    private fun ZipInputStream.readBytesCapped(limitBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            if (output.size() + read > limitBytes) {
                throw IllegalStateException("バックアップファイルの内容が大きすぎます")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun ZipOutputStream.writeJsonEntry(name: String, json: JSONObject) {
        putNextEntry(ZipEntry(name))
        write(json.toString().toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun manifestToJson(manifest: BackupManifest): JSONObject = JSONObject()
        .put("app", APP_PACKAGE_NAME)
        .put("format", manifest.formatVersion)
        .put("appVersion", manifest.appVersion)
        .put("exportedAt", manifest.exportedAtMillis)

    private fun parseManifest(text: String): BackupManifest {
        val json = JSONObject(text)
        val app = json.optString("app")
        if (app.isNotEmpty() && app != APP_PACKAGE_NAME) {
            throw IllegalStateException("別のアプリのバックアップファイルです")
        }
        return BackupManifest(
            formatVersion = json.optInt("format", 0),
            appVersion = json.optString("appVersion"),
            exportedAtMillis = json.optLong("exportedAt")
        )
    }

    private fun settingsToJson(settings: AppSettings): JSONObject = JSONObject()
        .put("theme", settings.themeMode.storageKey)
        .put("font", settings.fontMode.storageKey)
        .put("proximityNotification", settings.proximityNotificationEnabled)
        .put("trackerNotification", settings.trackerNotificationEnabled)
        .put("locationUpdateInterval", settings.locationUpdateIntervalSeconds)
        .put("proximityRadiusMeters", settings.proximityNotificationRadiusMeters)

    private fun parseSettings(text: String): AppSettings {
        val json = JSONObject(text)
        return AppSettings(
            proximityNotificationEnabled = json.optBoolean("proximityNotification", true),
            trackerNotificationEnabled = json.optBoolean("trackerNotification", true),
            // 外部ファイル由来の値なので、想定外の更新間隔は既定値に丸める
            locationUpdateIntervalSeconds = SettingsRepository.normalizeLocationUpdateInterval(
                json.optInt(
                    "locationUpdateInterval",
                    SettingsRepository.DEFAULT_LOCATION_INTERVAL_SECONDS
                )
            ),
            proximityNotificationRadiusMeters = SettingsRepository.normalizeProximityRadius(
                json.optInt(
                    "proximityRadiusMeters",
                    SettingsRepository.DEFAULT_PROXIMITY_RADIUS_METERS
                )
            ),
            themeMode = ThemeMode.fromStorageKey(json.optString("theme").ifEmpty { null }),
            fontMode = FontMode.fromStorageKey(json.optString("font").ifEmpty { null })
        )
    }
}

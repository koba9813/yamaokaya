package win.haya.doko

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun backupUri(name: String = "backup.zip"): Uri =
        Uri.fromFile(File(tempFolder.root, name))

    private fun writeZip(name: String, entries: List<Pair<String, ByteArray>>): Uri {
        val file = File(tempFolder.root, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (entryName, bytes) ->
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return Uri.fromFile(file)
    }

    private fun manifestJson(format: Int = BACKUP_FORMAT_VERSION, app: String = "win.haya.doko") =
        """{"app":"$app","format":$format,"appVersion":"V.test","exportedAt":1700000000000}"""
            .toByteArray()

    @Test
    fun exportAndImport_roundTripsSettings() {
        val settings = AppSettings(
            proximityNotificationEnabled = false,
            trackerNotificationEnabled = false,
            locationUpdateIntervalSeconds = 30,
            proximityNotificationRadiusMeters = 500,
            themeMode = ThemeMode.LIGHT,
            fontMode = FontMode.ZEN_MARU
        )

        val uri = backupUri()
        val manifest = runBlocking { BackupManager.export(context, uri, settings) }

        assertEquals(BACKUP_FORMAT_VERSION, manifest.formatVersion)
        assertTrue(manifest.appVersion.isNotEmpty())

        val imported = runBlocking { BackupManager.import(context, uri) }.importedSettings
        assertEquals(settings, imported)
    }

    @Test
    fun readManifest_returnsContents() {
        val uri = backupUri()
        runBlocking { BackupManager.export(context, uri, AppSettings()) }

        val manifest = runBlocking { BackupManager.readManifest(context, uri) }

        assertEquals(BACKUP_FORMAT_VERSION, manifest.formatVersion)
        assertTrue(manifest.exportedAtMillis > 0)
    }

    @Test
    fun import_failsForNewerFormatVersion() {
        val uri = writeZip(
            "newer.zip",
            listOf(
                "manifest.json" to manifestJson(format = BACKUP_FORMAT_VERSION + 1),
                "settings.json" to """{"theme":"light"}""".toByteArray()
            )
        )

        val error = runCatching { runBlocking { BackupManager.import(context, uri) } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("新しい形式"))
    }

    @Test
    fun import_failsForAnotherAppBackup() {
        val uri = writeZip(
            "other.zip",
            listOf("manifest.json" to manifestJson(app = "com.example.other"))
        )

        val error = runCatching { runBlocking { BackupManager.import(context, uri) } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("別のアプリ"))
    }

    @Test
    fun import_failsForFileWithoutManifest() {
        val uri = writeZip("broken.zip", listOf("settings.json" to "{}".toByteArray()))

        val error = runCatching { runBlocking { BackupManager.import(context, uri) } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("manifest.json"))
    }

    @Test
    fun import_clampsOutOfRangeValuesFromBackup() {
        val uri = writeZip(
            "out-of-range.zip",
            listOf(
                "manifest.json" to manifestJson(),
                "settings.json" to """
                    {"theme":"unknown","font":"unknown","locationUpdateInterval":7,"proximityRadiusMeters":9999}
                """.trimIndent().toByteArray()
            )
        )

        val imported = runBlocking { BackupManager.import(context, uri) }.importedSettings

        assertEquals(
            SettingsRepository.DEFAULT_LOCATION_INTERVAL_SECONDS,
            imported?.locationUpdateIntervalSeconds
        )
        assertEquals(
            SettingsRepository.DEFAULT_PROXIMITY_RADIUS_METERS,
            imported?.proximityNotificationRadiusMeters
        )
        // 不明なテーマ・フォントは既定値にフォールバックする
        assertEquals(ThemeMode.DARK, imported?.themeMode)
        assertEquals(FontMode.SMART_FONT_UI, imported?.fontMode)
    }

    @Test
    fun import_handlesEntryOrderAndBackslashSeparators() {
        val uri = writeZip(
            "reordered.zip",
            listOf(
                "settings.json" to """{"theme":"light"}""".toByteArray(),
                // 他ツールが作った ZIP は区切りが \ のことがある（無関係なエントリーは読み飛ばす）
                "photos\\00001.webp" to ByteArray(16),
                "manifest.json" to manifestJson()
            )
        )

        val imported = runBlocking { BackupManager.import(context, uri) }.importedSettings
        assertEquals(ThemeMode.LIGHT, imported?.themeMode)
    }

    @Test
    fun import_ignoresLegacyPhotoAndStampEntries() {
        // 旧バージョン（写真・スタンプラリー入り）のバックアップも設定だけ読めればよい
        val uri = writeZip(
            "legacy.zip",
            listOf(
                "manifest.json" to """{"app":"win.haya.doko","format":1,"exportedAt":1700000000000}"""
                    .toByteArray(),
                "photos.json" to """{"photos":[{"id":"00001.webp","shop":"旧店舗","timestamp":1}]}"""
                    .toByteArray(),
                "stamps.json" to """{"stamps":[{"shop":"旧店舗","count":3,"lastCheckIn":1}]}"""
                    .toByteArray(),
                "settings.json" to """{"theme":"yamaokaya","trackerNotification":false}""".toByteArray(),
                "photos/00001.webp" to ByteArray(1024)
            )
        )

        val imported = runBlocking { BackupManager.import(context, uri) }.importedSettings

        // 廃止した「レッド」（theme = "yamaokaya"）はダークに戻す
        assertEquals(ThemeMode.DARK, imported?.themeMode)
        assertEquals(false, imported?.trackerNotificationEnabled)
    }

    @Test
    fun import_withoutSettingsEntry_returnsNullSettings() {
        val uri = writeZip("no-settings.zip", listOf("manifest.json" to manifestJson()))

        assertNull(runBlocking { BackupManager.import(context, uri) }.importedSettings)
    }

    @Test
    fun import_rejectsZipWithTooManyEntries() {
        // 大量のエントリーで読み込みを長引かせられないよう、件数で打ち切る
        val entries = (1..100).map { index -> "entry-$index.bin" to ByteArray(1) }
        val uri = writeZip("many-entries.zip", entries + ("manifest.json" to manifestJson()))

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { BackupManager.import(context, uri) }
        }
        assertTrue(error.message.orEmpty().contains("不正なデータ"))
    }

    @Test
    fun suggestedFileName_containsTimestampAndHasZipExtension() {
        val name = BackupManager.suggestedFileName()

        assertTrue(name.startsWith("Ramen_backup_"))
        assertTrue(name.endsWith(".zip"))
    }
}

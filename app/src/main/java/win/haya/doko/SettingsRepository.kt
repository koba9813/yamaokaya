package win.haya.doko

import android.content.Context

data class AppSettings(
    val proximityNotificationEnabled: Boolean = true,
    val trackerNotificationEnabled: Boolean = true,
    val locationUpdateIntervalSeconds: Int = 10,
    val proximityNotificationRadiusMeters: Int = 50,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val fontMode: FontMode = FontMode.SMART_FONT_UI
)


class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    fun getSettings(): AppSettings {
        return AppSettings(
            proximityNotificationEnabled = prefs.getBoolean("proximity_notification", true),
            trackerNotificationEnabled = prefs.getBoolean("tracker_notification", true),
            locationUpdateIntervalSeconds = normalizeLocationUpdateInterval(
                prefs.getInt("location_update_interval", DEFAULT_LOCATION_INTERVAL_SECONDS)
            ),
            proximityNotificationRadiusMeters = normalizeProximityRadius(
                prefs.getInt("proximity_radius_meters", DEFAULT_PROXIMITY_RADIUS_METERS)
            ),
            themeMode = ThemeMode.fromStorageKey(prefs.getString("theme_mode", null)),
            fontMode = FontMode.fromStorageKey(prefs.getString("font_mode", null))
        )
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putBoolean("proximity_notification", settings.proximityNotificationEnabled)
            .putBoolean("tracker_notification", settings.trackerNotificationEnabled)
            .putInt(
                "location_update_interval",
                normalizeLocationUpdateInterval(settings.locationUpdateIntervalSeconds)
            )
            .putInt(
                "proximity_radius_meters",
                normalizeProximityRadius(settings.proximityNotificationRadiusMeters)
            )
            .putString("theme_mode", settings.themeMode.storageKey)
            .putString("font_mode", settings.fontMode.storageKey)
            .apply()
    }

    companion object {
        /**
         * 初回起動のチュートリアルを表示済みか。
         *
         * アプリを入れ直したらまた出したいので、バックアップには含めない。
         */
        fun hasSeenTutorial(context: Context): Boolean =
            preferences(context).getBoolean(KEY_TUTORIAL_SEEN, false)

        fun markTutorialSeen(context: Context) {
            preferences(context).edit().putBoolean(KEY_TUTORIAL_SEEN, true).apply()
        }

        private fun preferences(context: Context) =
            context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

        private const val PREFERENCES_NAME = "app_settings"
        private const val KEY_TUTORIAL_SEEN = "tutorial_seen"

        /** 設定画面で選べる位置情報の更新間隔（秒）。 */
        val LOCATION_UPDATE_INTERVAL_OPTIONS = listOf(5, 10, 30, 60)

        /** 設定画面で選べる接近通知の距離（メートル）。 */
        val PROXIMITY_RADIUS_OPTIONS = listOf(50, 100, 200, 500)

        /** 既定の位置情報の更新間隔（秒）。 */
        const val DEFAULT_LOCATION_INTERVAL_SECONDS = 10

        /** 既定の接近通知距離（メートル）。 */
        const val DEFAULT_PROXIMITY_RADIUS_METERS = 50

        /**
         * 想定外の値（0・負数・巨大な値）は既定値に丸める。
         * 0 秒のままだと位置情報の更新ループが止まらなくなるため。
         */
        fun normalizeLocationUpdateInterval(seconds: Int): Int =
            if (seconds in LOCATION_UPDATE_INTERVAL_OPTIONS) {
                seconds
            } else {
                DEFAULT_LOCATION_INTERVAL_SECONDS
            }

        /** 接近通知距離のバリデーション。想定外の値は既定値に丸める。 */
        fun normalizeProximityRadius(meters: Int): Int =
            if (meters in PROXIMITY_RADIUS_OPTIONS) {
                meters
            } else {
                DEFAULT_PROXIMITY_RADIUS_METERS
            }
    }
}

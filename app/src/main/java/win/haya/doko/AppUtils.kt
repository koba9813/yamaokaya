package win.haya.doko

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

/** このアプリの GitHub リポジトリ。 */
internal const val GITHUB_REPO_URL = "https://github.com/koba9813/yamaokaya"

/** 店舗データの出典（OpenStreetMap）。 */
internal const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"

@SuppressLint("DiscouragedApi")
internal fun resolveDrawableId(context: Context, name: String): Int {
    return context.resources.getIdentifier(name, "drawable", context.packageName)
}

internal fun getAppVersionName(context: Context): String {
    return try {
        @Suppress("DEPRECATION")
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        packageInfo.versionName ?: "unknown"
    } catch (_: Exception) {
        "unknown"
    }
}

/**
 * 端末内の地図アプリで座標を開く。
 *
 * `geo:` URI を使うため Google マップに依存しない。地図アプリが無い場合だけ
 * Google マップの URL をブラウザで開く。
 */
internal fun openCoordinatesInMapApp(
    context: Context,
    coordinates: Coordinates,
    shopName: String? = null
) {
    val label = shopName?.let { "(${Uri.encode(it)})" } ?: ""
    val intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("geo:0,0?q=${coordinates.lat},${coordinates.lon}$label")
    )
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        val fallback = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "https://www.google.com/maps/dir/?api=1&destination=${coordinates.lat},${coordinates.lon}"
            )
        )
        try {
            context.startActivity(fallback)
        } catch (_: ActivityNotFoundException) {
            // 地図アプリもブラウザも無い場合は何もしない
        }
    }
}

/** URL をブラウザ（Custom Tabs）で開く。Custom Tabs が無ければ通常のブラウザで開く。 */
internal fun openUrlInAppBrowser(context: Context, url: String) {
    val customTabsIntent = CustomTabsIntent.Builder()
        .setShowTitle(true)
        .build()

    try {
        customTabsIntent.launchUrl(context, Uri.parse(url))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

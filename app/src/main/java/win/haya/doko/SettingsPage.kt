package win.haya.doko

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/** 設定の中で開けるページ。ホームから 1 階層だけ潜る。 */
private enum class SettingsRoute(val title: String, val subtitle: String) {
    HOME("設定", "アプリの設定と開発者への連絡"),
    APPEARANCE("表示", "テーマとフォント"),
    NOTIFICATIONS("通知と位置情報", "位置情報の更新間隔と通知の距離"),
    DATA("バックアップ", "設定の引き継ぎ"),
    ABOUT("アプリについて", "バージョン・更新・リンク"),
    ADVANCED("上級者向け", "サーバーとの接続状況")
}

/**
 * 設定画面。
 *
 * よく使う連絡（開発者へのメッセージ・店舗情報の修正申請）を先頭に置き、
 * 細かい設定はページを分けて、ホームは 1 画面で見渡せるようにしている。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    appSettings: AppSettings,
    favoriteFirst: Boolean,
    onFavoriteFirstChange: (Boolean) -> Unit,
    onSettingsChanged: (AppSettings) -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenAddShop: () -> Unit,
    onOpenTutorial: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(appSettings) }
    var updateState by remember { mutableStateOf<UpdateFlowState>(UpdateFlowState.Hidden) }
    var route by rememberSaveable { mutableStateOf(SettingsRoute.HOME) }

    // バックアップの読み込みなど、外から設定が変わったときに表示を追従させる。
    LaunchedEffect(appSettings) {
        settings = appSettings
    }

    // 下の階層では端末の戻る操作でホーム設定に戻る（ホームではアプリの戻るに任せる）。
    BackHandler(enabled = route != SettingsRoute.HOME) {
        route = SettingsRoute.HOME
    }

    val apply: (AppSettings) -> Unit = { updated ->
        settings = updated
        onSettingsChanged(updated)
    }

    val checkUpdate: () -> Unit = {
        updateState = UpdateFlowState.Checking
        coroutineScope.launch {
            // 手動チェックではスキップ済みでも結果を表示する
            val result = checkForUpdate(context, respectSkip = false)
            if (result is UpdateFlowState.Available) {
                // アプリ内で案内済みとして記録し、通知との重複を防ぐ
                UpdateCheckWorker.markVersionNotified(context, result.release.versionName)
            }
            updateState = result
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = route.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (route != SettingsRoute.HOME) {
                            Text(
                                text = route.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (route == SettingsRoute.HOME) onClose() else route = SettingsRoute.HOME
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (route == SettingsRoute.HOME) "閉じる" else "設定に戻る"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                if (targetState == SettingsRoute.HOME) {
                    (slideInHorizontally(tween(280)) { -it / 4 } + fadeIn(tween(200)))
                        .togetherWith(
                            slideOutHorizontally(tween(240)) { it / 4 } + fadeOut(tween(160))
                        )
                } else {
                    (slideInHorizontally(tween(280)) { it / 4 } + fadeIn(tween(200)))
                        .togetherWith(
                            slideOutHorizontally(tween(240)) { -it / 4 } + fadeOut(tween(160))
                        )
                }
            },
            label = "settingsRoute"
        ) { target ->
            val pageModifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)

            when (target) {
                SettingsRoute.HOME -> SettingsHome(
                    settings = settings,
                    favoriteFirst = favoriteFirst,
                    onFavoriteFirstChange = onFavoriteFirstChange,
                    onOpenFeedback = onOpenFeedback,
                    onOpenAddShop = onOpenAddShop,
                    onOpenTutorial = onOpenTutorial,
                    onOpenRoute = { route = it },
                    onSettingsChanged = apply,
                    modifier = pageModifier
                )

                SettingsRoute.APPEARANCE -> AppearancePage(
                    themeMode = settings.themeMode,
                    fontMode = settings.fontMode,
                    onThemeSelected = { apply(settings.copy(themeMode = it)) },
                    onFontSelected = { apply(settings.copy(fontMode = it)) },
                    modifier = pageModifier
                )

                SettingsRoute.NOTIFICATIONS -> NotificationPage(
                    settings = settings,
                    onSettingsChanged = apply,
                    modifier = pageModifier
                )

                SettingsRoute.DATA -> BackupPage(
                    settings = settings,
                    onSettingsImported = apply,
                    modifier = pageModifier
                )

                SettingsRoute.ABOUT -> AboutPage(
                    updateState = updateState,
                    onCheckUpdate = checkUpdate,
                    modifier = pageModifier
                )

                SettingsRoute.ADVANCED -> AdvancedPage(modifier = pageModifier)
            }
        }

        UpdateFlow(
            state = updateState,
            onStateChange = { updateState = it },
            onDismiss = {
                if (updateState !is UpdateFlowState.Downloading) {
                    updateState = UpdateFlowState.Hidden
                }
            }
        )
    }
}

/** 設定のホーム。連絡 → 表示 → 通知 → データ → アプリ の順に並べる。 */
@Composable
private fun SettingsHome(
    settings: AppSettings,
    favoriteFirst: Boolean,
    onFavoriteFirstChange: (Boolean) -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenAddShop: () -> Unit,
    onOpenTutorial: () -> Unit,
    onOpenRoute: (SettingsRoute) -> Unit,
    onSettingsChanged: (AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        // 一番よく使う 2 つ。ここから 1 タップで送れるようにする。
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Email,
                title = "開発者にメッセージ",
                subtitle = "不具合・アイデア・質問を直接やり取り（返信もアプリに届きます）",
                onClick = onOpenFeedback,
                highlight = true
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.Add,
                title = "店舗を追加",
                subtitle = "マップにないラーメン店を開発者に申請する",
                onClick = onOpenAddShop,
                highlight = true
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.MenuBook,
                title = "チュートリアル",
                subtitle = "使い方と、必要な権限の確認",
                onClick = onOpenTutorial,
                highlight = true
            )
        }
        Text(
            text = "メッセージと店舗の申請は匿名で送れます。送った内容は開発者が確認してデータに反映します。" +
                "スレッドは端末に保存され、開発者の返信をこのアプリで読めます。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp)
        )

        SectionTitle(title = "表示")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Palette,
                title = "テーマ",
                trailingText = settings.themeMode.displayName,
                onClick = { onOpenRoute(SettingsRoute.APPEARANCE) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.TextFields,
                title = "フォント",
                trailingText = settings.fontMode.displayName,
                onClick = { onOpenRoute(SettingsRoute.APPEARANCE) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                icon = Icons.Filled.Star,
                title = "お気に入りを優先",
                subtitle = "お気に入りの系列店があれば、最寄りより優先して表示する",
                checked = favoriteFirst,
                onCheckedChange = onFavoriteFirstChange
            )
        }

        SectionTitle(title = "通知と位置情報")
        SettingsGroup {
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "接近通知",
                subtitle = "店舗の ${settings.proximityNotificationRadiusMeters}m 以内でお知らせ",
                checked = settings.proximityNotificationEnabled,
                onCheckedChange = {
                    onSettingsChanged(settings.copy(proximityNotificationEnabled = it))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                icon = Icons.Filled.NotificationsActive,
                title = "常時通知",
                subtitle = "通知バーに最寄り店舗までの距離を出し続ける",
                checked = settings.trackerNotificationEnabled,
                onCheckedChange = {
                    onSettingsChanged(settings.copy(trackerNotificationEnabled = it))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.Tune,
                title = "詳細設定",
                subtitle = "更新間隔・通知する距離・権限",
                trailingText = "${settings.locationUpdateIntervalSeconds}秒 / ${settings.proximityNotificationRadiusMeters}m",
                onClick = { onOpenRoute(SettingsRoute.NOTIFICATIONS) }
            )
        }

        SectionTitle(title = "データ")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Folder,
                title = "バックアップと復元",
                subtitle = "テーマ・フォント・通知などの設定を書き出し / 読み込み",
                onClick = { onOpenRoute(SettingsRoute.DATA) }
            )
        }

        SectionTitle(title = "アプリ")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Info,
                title = "バージョンと更新",
                subtitle = "更新・ライセンス・リンク",
                trailingText = getAppVersionName(LocalContext.current),
                onClick = { onOpenRoute(SettingsRoute.ABOUT) }
            )
        }

        SectionTitle(title = "上級者向け")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.NetworkCheck,
                title = "サーバーとの接続状況",
                subtitle = "フィードバック / Susutter の応答と、この端末の状態",
                onClick = { onOpenRoute(SettingsRoute.ADVANCED) }
            )
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

/** 表示（テーマ・フォント）のページ。 */
@Composable
private fun AppearancePage(
    themeMode: ThemeMode,
    fontMode: FontMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onFontSelected: (FontMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "テーマ",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        ThemeOption(
                            mode = mode,
                            selected = themeMode == mode,
                            onClick = { onThemeSelected(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = themeMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "フォント",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FontMode.entries.forEach { mode ->
                        FontOption(
                            mode = mode,
                            selected = fontMode == mode,
                            onClick = { onFontSelected(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = fontMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

/** 通知と位置情報の詳細ページ。 */
@Composable
private fun NotificationPage(
    settings: AppSettings,
    onSettingsChanged: (AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        SectionTitle(title = "位置情報")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Tune,
                title = "位置情報の権限",
                subtitle = "OS の設定から変更できます",
                onClick = {
                    val intent = Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    ).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "位置情報の更新間隔",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "短いほど距離と方角がすぐ追従します（電池は減ります）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsRepository.LOCATION_UPDATE_INTERVAL_OPTIONS.forEach { seconds ->
                        FilterChip(
                            selected = settings.locationUpdateIntervalSeconds == seconds,
                            onClick = {
                                onSettingsChanged(
                                    settings.copy(locationUpdateIntervalSeconds = seconds)
                                )
                            },
                            label = { Text("${seconds}秒") }
                        )
                    }
                }
            }
        }

        SectionTitle(title = "通知")
        SettingsGroup {
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "接近通知",
                subtitle = "店舗の近くでお知らせします",
                checked = settings.proximityNotificationEnabled,
                onCheckedChange = {
                    onSettingsChanged(settings.copy(proximityNotificationEnabled = it))
                }
            )
            if (settings.proximityNotificationEnabled) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = "通知する距離",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingsRepository.PROXIMITY_RADIUS_OPTIONS.forEach { meters ->
                            FilterChip(
                                selected = settings.proximityNotificationRadiusMeters == meters,
                                onClick = {
                                    onSettingsChanged(
                                        settings.copy(proximityNotificationRadiusMeters = meters)
                                    )
                                },
                                label = { Text("${meters}m") }
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                icon = Icons.Filled.NotificationsActive,
                title = "常時通知",
                subtitle = "通知バーに最寄り店舗までの距離を常時表示",
                checked = settings.trackerNotificationEnabled,
                onCheckedChange = {
                    onSettingsChanged(settings.copy(trackerNotificationEnabled = it))
                }
            )
        }

        Text(
            text = "「ここだ！」の判定と接近通知は、店舗から 50m 以内で切り替わる表示とは別に設定できます。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))
    }
}

/** バックアップのページ。 */
@Composable
private fun BackupPage(
    settings: AppSettings,
    onSettingsImported: (AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        BackupSection(
            currentSettings = settings,
            onSettingsImported = onSettingsImported
        )
        Spacer(modifier = Modifier.height(28.dp))
    }
}

/** アプリについて（更新・バージョン・リンク）のページ。 */
@Composable
private fun AboutPage(
    updateState: UpdateFlowState,
    onCheckUpdate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        SectionTitle(title = "更新")
        SettingsGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (BuildConfig.SELF_UPDATE_ENABLED) "最新版を確認" else "更新",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (BuildConfig.SELF_UPDATE_ENABLED) {
                            "GitHub Releases から APK を取得します"
                        } else {
                            "このバージョンは F-Droid から配布されています"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                if (BuildConfig.SELF_UPDATE_ENABLED) {
                    when (updateState) {
                        is UpdateFlowState.Checking -> CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp
                        )

                        else -> OutlinedButton(onClick = onCheckUpdate) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("確認")
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { uriHandler.openUri("https://f-droid.org/packages/win.haya.doko/") }
                    ) {
                        Text("F-Droid")
                    }
                }
            }
        }

        SectionTitle(title = "このアプリ")
        SettingsGroup {
            InfoRow(title = "バージョン", value = getAppVersionName(context))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(title = "登録店舗数", value = "${ShopFinder.getShopCount()} 店舗")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(title = "店舗データ", value = "OpenStreetMap（ODbL 1.0）")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SourceList()
        }

        SectionTitle(title = "リンク")
        SettingsGroup {
            SettingsRow(
                icon = Icons.Filled.Star,
                title = "GitHub リポジトリ",
                subtitle = "ソースコードとリリース",
                onClick = { uriHandler.openUri("https://github.com/koba9813/yamaokaya") }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.Info,
                title = "GitHub Issue を作成",
                subtitle = "バグ報告や機能リクエスト",
                onClick = { uriHandler.openUri("https://github.com/koba9813/yamaokaya/issues/new") }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.Email,
                title = "メールで送る",
                subtitle = "Ramen is Doko? - 意見・要望",
                onClick = {
                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = Uri.parse("mailto:")
                        putExtra(Intent.EXTRA_SUBJECT, "Ramen is Doko? - 意見・要望")
                    }
                    if (intent.resolveActivity(context.packageManager) != null) {
                        context.startActivity(intent)
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsRow(
                icon = Icons.Filled.Star,
                title = "開発者",
                subtitle = "GitHub @koba9813 / Special Thanks: Photo by Sagara",
                onClick = { uriHandler.openUri("https://github.com/koba9813") }
            )
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

/**
 * 上級者向けの診断ページ。
 *
 * アプリが使うサーバーの `/health` を叩いて、繋がるかどうかと応答時間を表示する。
 * 送るのは公開の稼働確認だけで、位置情報やログイン情報は含めない。
 */
@Composable
private fun AdvancedPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checks by remember { mutableStateOf<Map<ServerTarget, ServerCheck>>(emptyMap()) }
    var checkingAll by remember { mutableStateOf(false) }
    val anyChecking = checks.values.any { it is ServerCheck.Checking }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "アプリが使うサーバーに繋がるかを確認します。" +
                "位置情報やログイン情報は送らず、公開の稼働確認（/health）だけを叩きます。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(
            onClick = { checkingAll = true },
            enabled = !checkingAll && !anyChecking,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Filled.NetworkCheck,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("すべて確認する")
        }

        // 「すべて確認する」を押したときだけ、全サーバーを順に確認する
        LaunchedEffect(checkingAll) {
            if (!checkingAll) return@LaunchedEffect
            ServerTarget.entries.forEach { target ->
                checks = checks + (target to ServerCheck.Checking)
                val result = ServerStatusChecker.check(target.healthUrl)
                checks = checks + (target to result)
            }
            checkingAll = false
        }

        // 開いたときに 1 回だけ自動で確認する
        LaunchedEffect(Unit) {
            ServerTarget.entries.forEach { target ->
                scope.launch {
                    checks = checks + (target to ServerCheck.Checking)
                    val result = ServerStatusChecker.check(target.healthUrl)
                    checks = checks + (target to result)
                }
            }
        }

        SectionTitle(title = "サーバー")
        ServerTarget.entries.forEach { target ->
            val check = checks[target] ?: ServerCheck.Idle
            ServerStatusCard(
                target = target,
                check = check,
                onRetry = {
                    scope.launch {
                        checks = checks + (target to ServerCheck.Checking)
                        val result = ServerStatusChecker.check(target.healthUrl)
                        checks = checks + (target to result)
                    }
                }
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        SectionTitle(title = "この端末")
        SettingsGroup {
            InfoRow(title = "アプリ", value = getAppVersionName(context))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(
                title = "配布",
                value = if (BuildConfig.SELF_UPDATE_ENABLED) "GitHub Releases" else "F-Droid"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(
                title = "Susutter のログイン",
                value = if (SusutterSession(context).token() != null) "ログイン済み" else "未ログイン"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(
                title = "Android",
                value = "${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            InfoRow(title = "登録店舗数", value = "${ShopFinder.getShopCount()} 店舗")
        }

        Text(
            text = "エラーが出るときは、まず端末がネットワークに繋がっているかを確認してください。" +
                "「名前解決に失敗しました」はオフラインや DNS の問題、「応答がありません」は" +
                "サーバー側の停止やトンネルの切断が考えられます。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))
    }
}

/** 1 つのサーバーの状態カード。 */
@Composable
private fun ServerStatusCard(
    target: ServerTarget,
    check: ServerCheck,
    onRetry: () -> Unit
) {
    SettingsGroup {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.NetworkCheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = target.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = target.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(check = check)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = target.healthUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = check.summary(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (check) {
                        is ServerCheck.Failed -> MaterialTheme.colorScheme.error
                        is ServerCheck.Ok -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onRetry,
                    enabled = check !is ServerCheck.Checking
                ) {
                    Text("再確認")
                }
            }
            val checkedAt = when (check) {
                is ServerCheck.Ok -> check.checkedAtMillis
                is ServerCheck.Failed -> check.checkedAtMillis
                else -> null
            }
            checkedAt?.let {
                Text(
                    text = "最終確認 ${ClockFormat.format(it)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 状態を表す小さなラベル。 */
@Composable
private fun StatusPill(check: ServerCheck) {
    val container = when (check) {
        ServerCheck.Idle, ServerCheck.Checking -> MaterialTheme.colorScheme.surfaceContainerHighest
        // エラーと紛らわしくないよう、OK はセカンダリ（金寄りの色）で示す
        is ServerCheck.Ok -> MaterialTheme.colorScheme.secondaryContainer
        is ServerCheck.Failed -> MaterialTheme.colorScheme.errorContainer
    }
    val content = when (check) {
        ServerCheck.Idle, ServerCheck.Checking -> MaterialTheme.colorScheme.onSurfaceVariant
        is ServerCheck.Ok -> MaterialTheme.colorScheme.onSecondaryContainer
        is ServerCheck.Failed -> MaterialTheme.colorScheme.onErrorContainer
    }
    val label = when (check) {
        ServerCheck.Idle -> "未確認"
        ServerCheck.Checking -> "確認中"
        is ServerCheck.Ok -> "接続OK"
        is ServerCheck.Failed -> "エラー"
    }
    Surface(color = container, shape = CircleShape) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** 最終確認時刻の表示（時:分:秒）。 */
private val ClockFormat = SimpleDateFormat("H:mm:ss", Locale.JAPAN)

/** セクションの見出し。設定の各ページで共通に使う。 */
@Composable
internal fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 18.dp, bottom = 6.dp)
    )
}

/** 設定のまとまり。角丸の面にまとめて、区切り線で行を分ける。 */
@Composable
private fun SettingsGroup(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column { content() }
    }
}

/**
 * 設定の 1 行。
 *
 * [onClick] を渡すとタップでき、右端に矢印が出る。[trailingText] は現在値の表示に使う。
 */
@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    onClick: (() -> Unit)? = null,
    highlight: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (highlight) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlight) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailingText != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        trailing?.invoke()
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** スイッチ付きの設定行。 */
@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsRow(
        icon = icon,
        title = title,
        subtitle = subtitle,
        trailing = {
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

/**
 * チェーン店の支店名を取得している公式店舗検索の一覧。
 *
 * 店舗データ自体は OpenStreetMap 由来で、OSM に支店名が無い店舗だけを
 * 各社の公式店舗検索（`tools/fetch_chain_shops.py`）の店名で補っている。
 */
private val CHAIN_NAME_SOURCES = listOf(
    "幸楽苑" to "stores.kourakuen.co.jp",
    "一蘭" to "ichiran.com",
    "蒙古タンメン中本" to "www.moukotanmen-nakamoto.com",
    "神座" to "kamukura.co.jp",
    "田所商店" to "misoya.net",
    "くるまやラーメン" to "www.kurumaya.co.jp",
    "魁力屋" to "shop.kairikiya.co.jp"
)

/** 取得元の内訳。見出しの下に、参照先のドメインを並べる。 */
@Composable
private fun SourceList(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(
            text = "支店名の出典",
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = "チェーン店は、OSM に支店名が無い店舗だけ各社の公式店舗検索の店名にしています。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        CHAIN_NAME_SOURCES.forEach { (chain, host) ->
            Text(
                text = "$chain（$host）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 値を出すだけの行（バージョンなど）。 */
@Composable
private fun InfoRow(title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * フォント選択カード。各フォントで「あアA」を描画し、見た目の違いが分かるようにする。
 */
@Composable
private fun FontOption(
    mode: FontMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = MaterialTheme.shapes.large
    val fontFamily = fontFamilyFor(mode)

    Column(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = shape
            )
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                } else {
                    Color.Transparent
                }
            )
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "あアA",
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = fontFamily,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = mode.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            if (selected) {
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "選択中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * テーマ選択カード。実際に適用される配色をミニプレビューで表示し、
 * 選択中のテーマは枠線とチェックマークで分かるようにする。
 */
@Composable
private fun ThemeOption(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = colorSchemeFor(mode)
    val shape = MaterialTheme.shapes.large

    Column(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = shape
            )
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                } else {
                    Color.Transparent
                }
            )
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ThemePreview(
            scheme = scheme,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = mode.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            if (selected) {
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "選択中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/** テーマの配色（背景・文字・カード・ボタン・アクセント）を示すミニプレビュー。 */
@Composable
private fun ThemePreview(
    scheme: ColorScheme,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(scheme.background)
            .border(1.dp, scheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .height(5.dp)
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.75f))
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(scheme.surfaceContainerHigh)
                .padding(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .height(4.dp)
                    .fillMaxWidth(0.85f)
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.8f))
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .height(4.dp)
                    .fillMaxWidth(0.55f)
                    .clip(CircleShape)
                    .background(scheme.onSurfaceVariant.copy(alpha = 0.8f))
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .height(10.dp)
                    .fillMaxWidth(0.6f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(scheme.primary)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(scheme.secondary)
            )
        }
    }
}

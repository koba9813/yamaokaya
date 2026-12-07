package win.haya.doko

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * 使い方と権限の案内。
 *
 * 初回起動（スプラッシュのあと 1 度だけ）と、設定 >「チュートリアル」から開く。
 * 権限は「なぜ必要か」を添えて、その場で許可できるようにしている。
 */
@Composable
internal fun TutorialPage(onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // 設定画面から戻ってきたときにも許可状態を取り直す
    var refreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshTick++ }

    val locationGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    val notificationGranted = remember(refreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val installAllowed = remember(refreshTick) {
        !BuildConfig.SELF_UPDATE_ENABLED || UpdateChecker.canInstallPackages(context)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // ヘッダー
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "閉じる")
                }
                Text(
                    text = "はじめかた",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "近くのラーメン店までの距離と方角を出すアプリです。" +
                        "使い方と、先に許可しておくと便利なものをまとめました。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(16.dp))
                SectionTitle(title = "使い方")
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        TutorialUsageRow(
                            icon = Icons.Filled.Explore,
                            title = "写真の上側がお店の方向",
                            body = "端末を回すと写真が回り、お店がある方角を指します。下には距離が出ます。"
                        )
                        TutorialUsageRow(
                            icon = Icons.Filled.MyLocation,
                            title = "50m 以内で「Koko」",
                            body = "お店の近くまで来ると表示が「ここだ！」に変わります。写真をタップすると別の写真に切り替わります。"
                        )
                        TutorialUsageRow(
                            icon = Icons.Filled.Check,
                            title = "お気に入りと近い店舗",
                            body = "店名の右の ☆ でお気に入りに登録（チェーン店は系列店をまとめて登録できます）。" +
                                "画面下の「近い店舗」から、近い順に 15 件まで選べます。"
                        )
                        TutorialUsageRow(
                            icon = Icons.Filled.SettingsApplications,
                            title = "地図と店舗の追加",
                            body = "右上の地図アイコンで店舗を地図に表示できます。マップにないお店は" +
                                "「店舗を追加」から開発者に申請できます（地図の長押しでも開きます）。"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                SectionTitle(title = "許可しておくもの")
                Text(
                    text = "どれもアプリの機能のためだけに使います。位置情報を開発者のサーバーへ送ることはありません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                )

                PermissionCard(
                    icon = Icons.Filled.MyLocation,
                    title = "正確な位置情報",
                    reason = "お店までの距離と方角を出すために使います。" +
                        "おおよその位置だと数百メートルずれて、別の店を指してしまいます。",
                    granted = locationGranted,
                    actionLabel = "位置情報を許可",
                    onAction = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    },
                    settingsLabel = "アプリの設定を開く",
                    onOpenSettings = { context.openAppSettings() }
                )

                Spacer(modifier = Modifier.height(12.dp))
                PermissionCard(
                    icon = Icons.Filled.Notifications,
                    title = "通知",
                    reason = "お気に入りのお店の近くに来たことや、新しいバージョンの公開を知らせるために使います。" +
                        "通知を止めても、アプリの表示はそのまま使えます。",
                    granted = notificationGranted,
                    actionLabel = "通知を許可",
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(
                                arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                            )
                        } else {
                            context.openNotificationSettings()
                        }
                    },
                    settingsLabel = "通知の設定を開く",
                    onOpenSettings = { context.openNotificationSettings() }
                )

                if (BuildConfig.SELF_UPDATE_ENABLED) {
                    Spacer(modifier = Modifier.height(12.dp))
                    PermissionCard(
                        icon = Icons.Filled.SettingsApplications,
                        title = "不明なアプリのインストール",
                        reason = "GitHub で配布している APK に、アプリの中で更新するために使います。" +
                            "F-Droid 版では使いません。",
                        granted = installAllowed,
                        actionLabel = "許可する",
                        onAction = { UpdateChecker.openInstallPermissionSettings(context) },
                        settingsLabel = "設定を開く",
                        onOpenSettings = { UpdateChecker.openInstallPermissionSettings(context) }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text("はじめる")
                }
                Spacer(modifier = Modifier.height(28.dp))
            }
        }
    }
}

/** 使い方の 1 項目。 */
@Composable
private fun TutorialUsageRow(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(9.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 権限 1 つ分。何のために使うかと、許可するための導線を出す。 */
@Composable
private fun PermissionCard(
    icon: ImageVector,
    title: String,
    reason: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    settingsLabel: String,
    onOpenSettings: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(granted = granted)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!granted) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onAction) {
                        Text(actionLabel)
                    }
                    OutlinedButton(onClick = onOpenSettings) {
                        Text(settingsLabel)
                    }
                }
            }
        }
    }
}

/** 「許可済み / 未許可」の小さなバッジ。 */
@Composable
private fun StatusPill(granted: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (granted) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
    ) {
        Text(
            text = if (granted) "許可済み" else "未許可",
            style = MaterialTheme.typography.labelSmall,
            color = if (granted) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private fun Context.openAppSettings() {
    val intent = android.content.Intent(
        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        android.net.Uri.parse("package:$packageName")
    )
    runCatching { startActivity(intent) }
}

private fun Context.openNotificationSettings() {
    val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
    runCatching { startActivity(intent) }
}

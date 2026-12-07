package win.haya.doko

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** チュートリアルの 1 ページ。 */
private enum class TutorialStep {
    /** 使い方の紹介。 */
    INTRO,

    /** 正確な位置情報の許可。 */
    LOCATION,

    /** 通知の許可。 */
    NOTIFICATION,

    /** 不明なアプリのインストールの許可（GitHub 版のみ）。 */
    INSTALL,

    /** まとめ。 */
    DONE,

    /** 最後のページ。表示中の店舗でお気に入りを試す。 */
    FAVORITE
}

/**
 * 使い方と権限の案内。
 *
 * 初回起動（スプラッシュのあと 1 度だけ）と、設定 >「チュートリアル」から開く。
 * 1 ページ 1 テーマで進み、許可できたら自動で次のページへ移る。
 *
 * [shop] はホーム画面に出ている店舗で、最後のページのお気に入り登録に使う。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TutorialPage(
    onClose: () -> Unit,
    shop: ShopInfo? = null,
    isFavorite: Boolean = false,
    onFavoriteRequest: (ShopInfo) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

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

    // 端末や配布経路によって必要なページだけを並べる
    val steps = remember {
        buildList {
            add(TutorialStep.INTRO)
            add(TutorialStep.LOCATION)
            add(TutorialStep.NOTIFICATION)
            if (BuildConfig.SELF_UPDATE_ENABLED) add(TutorialStep.INSTALL)
            add(TutorialStep.DONE)
            add(TutorialStep.FAVORITE)
        }
    }
    val pagerState = rememberPagerState(pageCount = { steps.size })
    val currentStep = steps.getOrNull(pagerState.currentPage) ?: TutorialStep.INTRO
    val isLast = pagerState.currentPage == steps.lastIndex

    fun goNext() {
        if (isLast) {
            onClose()
        } else {
            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
        }
    }

    // 1 つのことが終わったら次へ進む（許可できたページは自動で送る）。
    // すでに送ったページには戻ってきたときも送らない。
    // 最後のページでお気に入りを登録したか（すでに登録済みだった場合と文言を分ける）
    var favoriteRegistered by remember { mutableStateOf(false) }

    val autoAdvancedFrom = remember { mutableStateOf(emptySet<TutorialStep>()) }
    LaunchedEffect(
        pagerState.currentPage,
        locationGranted,
        notificationGranted,
        installAllowed
    ) {
        val step = steps.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        val granted = when (step) {
            TutorialStep.LOCATION -> locationGranted
            TutorialStep.NOTIFICATION -> notificationGranted
            TutorialStep.INSTALL -> installAllowed
            else -> false
        }
        if (!granted || step in autoAdvancedFrom.value) return@LaunchedEffect
        autoAdvancedFrom.value = autoAdvancedFrom.value + step
        delay(600)
        // 待っている間に自分でめくっていたら何もしない
        if (pagerState.currentPage == steps.indexOf(step)) {
            // LaunchedEffect の再起動でアニメーションが中断されないよう scope で動かす
            scope.launch {
                pagerState.animateScrollToPage(
                    (steps.indexOf(step) + 1).coerceAtMost(steps.lastIndex)
                )
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // ヘッダー（戻る + 何ページ目か）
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
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${pagerState.currentPage + 1} / ${steps.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            LinearProgressIndicator(
                progress = { (pagerState.currentPage + 1f) / steps.size },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.Top
            ) { page ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    when (steps[page]) {
                        TutorialStep.INTRO -> IntroStep()
                        TutorialStep.LOCATION -> PermissionStep(
                            icon = Icons.Filled.MyLocation,
                            title = "正確な位置情報",
                            granted = locationGranted,
                            reason = "お店までの距離と方角を出すために使います。" +
                                "おおよその位置だと数百メートルずれて、別の店を指してしまいます。",
                            hint = "許可の画面で「正確な位置情報」もオンにしてください。",
                            grantedMessage = "距離と方角を出せるようになりました。"
                        )

                        TutorialStep.NOTIFICATION -> PermissionStep(
                            icon = Icons.Filled.Notifications,
                            title = "通知",
                            granted = notificationGranted,
                            reason = "お気に入りのお店の近くに来たことや、新しいバージョンの公開を知らせるために使います。" +
                                "通知を止めても、アプリの表示はそのまま使えます。",
                            hint = "あとから設定 >「通知と位置情報」でも切り替えられます。",
                            grantedMessage = "お店の近くに来たときに知らせます。"
                        )

                        TutorialStep.INSTALL -> PermissionStep(
                            icon = Icons.Filled.SettingsApplications,
                            title = "不明なアプリのインストール",
                            granted = installAllowed,
                            reason = "GitHub で配布している APK に、アプリの中で更新するために使います。" +
                                "F-Droid 版では使いません。",
                            hint = "許可の画面で「この提供元を許可」をオンにしてください。" +
                                "許可しない場合は、このまま次のページへ進んでも大丈夫です。",
                            grantedMessage = "アプリの中で更新できるようになりました。"
                        )

                        TutorialStep.DONE -> DoneStep(
                            locationGranted = locationGranted,
                            notificationGranted = notificationGranted,
                            installAllowed = installAllowed
                        )

                        TutorialStep.FAVORITE -> FavoriteStep(
                            shop = shop,
                            isFavorite = isFavorite,
                            registeredHere = favoriteRegistered
                        )
                    }
                }
            }

            // 下部の操作
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pagerState.currentPage > 0) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                }
                            },
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text("戻る")
                        }
                    }

                    when (currentStep) {
                        TutorialStep.INTRO -> {
                            Button(onClick = ::goNext, modifier = Modifier.weight(1f).height(52.dp)) {
                                Text("次へ")
                            }
                        }

                        TutorialStep.LOCATION -> PermissionActions(
                            granted = locationGranted,
                            onRequest = {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            onOpenSettings = { context.openAppSettings() },
                            onNext = ::goNext,
                            modifier = Modifier.weight(1f)
                        )

                        TutorialStep.NOTIFICATION -> PermissionActions(
                            granted = notificationGranted,
                            onRequest = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(
                                        arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                                    )
                                } else {
                                    context.openNotificationSettings()
                                }
                            },
                            onOpenSettings = { context.openNotificationSettings() },
                            onNext = ::goNext,
                            modifier = Modifier.weight(1f)
                        )

                        TutorialStep.INSTALL -> PermissionActions(
                            granted = installAllowed,
                            onRequest = { UpdateChecker.openInstallPermissionSettings(context) },
                            onOpenSettings = { UpdateChecker.openInstallPermissionSettings(context) },
                            onNext = ::goNext,
                            showSecondary = false,
                            modifier = Modifier.weight(1f)
                        )

                        TutorialStep.DONE -> {
                            Button(onClick = ::goNext, modifier = Modifier.weight(1f).height(52.dp)) {
                                Text("次へ")
                            }
                        }

                        TutorialStep.FAVORITE -> FavoriteActions(
                            shop = shop,
                            isFavorite = isFavorite,
                            onFavoriteRequest = {
                                favoriteRegistered = true
                                onFavoriteRequest(it)
                            },
                            onClose = onClose,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

/** 1 ページ目: 使い方。 */
@Composable
private fun IntroStep() {
    Text(
        text = "近くのラーメン店までの距離と方角を出すアプリです。",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = "つぎのページで、使うための許可を 1 つずつ確認します。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(16.dp))
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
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
                icon = Icons.Filled.Star,
                title = "お気に入りと近い店舗",
                body = "店名の右の ☆ でお気に入りに登録（チェーン店は系列店をまとめて登録できます）。" +
                    "画面下の「近い店舗」から、近い順に 15 件まで選べます。"
            )
            TutorialUsageRow(
                icon = Icons.Filled.Map,
                title = "地図と店舗の追加",
                body = "右上の地図アイコンで店舗を地図に表示できます。マップにないお店は" +
                    "「店舗を追加」から開発者に申請できます（地図の長押しでも開きます）。"
            )
        }
    }
}

/** 権限のページ。何のために使うかを大きく見せる。 */
@Composable
private fun PermissionStep(
    icon: ImageVector,
    title: String,
    granted: Boolean,
    reason: String,
    hint: String,
    grantedMessage: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(11.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            StatusPill(granted = granted)
        }
    }

    Spacer(modifier = Modifier.height(16.dp))
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "なぜ必要か",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = reason, style = MaterialTheme.typography.bodyMedium)
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    AnimatedVisibility(visible = granted) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = grantedMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
    AnimatedVisibility(visible = !granted) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 最後のページ: 許可できたもののまとめ。 */
@Composable
private fun DoneStep(
    locationGranted: Boolean,
    notificationGranted: Boolean,
    installAllowed: Boolean
) {
    Text(
        text = "準備できました",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = "許可はあとから設定でいつでも変えられます。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(16.dp))
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SummaryRow("正確な位置情報", locationGranted)
            SummaryRow("通知", notificationGranted)
            if (BuildConfig.SELF_UPDATE_ENABLED) {
                SummaryRow("不明なアプリのインストール", installAllowed)
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Email,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "不具合や機能の要望などは、ホーム画面右上のメールアイコン" +
                    "（開発者へのメッセージ）から送ってください。",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    Spacer(modifier = Modifier.height(16.dp))
    Text(
        text = "許可していない項目があっても、できることはそのまま使えます。" +
            "あとで設定 >「チュートリアル」からこの画面を開き直せます。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Start
    )
}

/** 最後のページ: 表示中の店舗でお気に入りを試す。 */
@Composable
private fun FavoriteStep(shop: ShopInfo?, isFavorite: Boolean, registeredHere: Boolean) {
    Text(
        text = "試しにお気に入りの店舗を登録してみよう！",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = "お気に入りは、ホーム画面の店名の右にある ☆ からいつでも登録・解除できます。" +
            "チェーン店は系列店をまとめて登録できます。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(16.dp))
    if (shop == null) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "いまはまだ最寄りの店舗が決まっていません。ホーム画面に戻って店舗が出たら、" +
                    "設定 >「チュートリアル」からこの画面を開き直せます。",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
        }
        return
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    modifier = Modifier.padding(11.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = shop.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = shop.category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FavoritePill(isFavorite = isFavorite)
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    AnimatedVisibility(visible = isFavorite) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (registeredHere) {
                        "お気に入りに登録できました。ホーム画面の表示も切り替わります。"
                    } else {
                        "この店舗はすでにお気に入りに入っています。☆ をもう一度押すと解除できます。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

/** 最後のページの下部ボタン。未登録なら「お気に入りに登録 / あとで」、登録済みなら「はじめる」。 */
@Composable
private fun FavoriteActions(
    shop: ShopInfo?,
    isFavorite: Boolean,
    onFavoriteRequest: (ShopInfo) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (shop == null || isFavorite) {
        Button(onClick = onClose, modifier = modifier.height(52.dp)) {
            Text("はじめる")
        }
        return
    }

    Column(modifier = modifier) {
        Button(
            onClick = { onFavoriteRequest(shop) },
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Text("お気に入りに登録")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            TextButton(onClick = onClose) {
                Text("あとで")
            }
        }
    }
}

/** 「登録済み / 未登録」の小さなバッジ。 */
@Composable
private fun FavoritePill(isFavorite: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (isFavorite) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
    ) {
        Text(
            text = if (isFavorite) "登録済み" else "未登録",
            style = MaterialTheme.typography.labelSmall,
            color = if (isFavorite) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SummaryRow(label: String, granted: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (granted) Icons.Filled.Check else Icons.Filled.Close,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        StatusPill(granted = granted)
    }
}

/** 権限ページの下部ボタン。未許可なら「許可する / あとで」、許可済みなら「次へ」。 */
@Composable
private fun PermissionActions(
    granted: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    showSecondary: Boolean = true
) {
    if (granted) {
        Button(onClick = onNext, modifier = modifier.height(52.dp)) {
            Text("次へ")
        }
        return
    }

    Column(modifier = modifier) {
        Button(onClick = onRequest, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("許可する")
        }
        if (showSecondary) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = onNext) {
                    Text("あとで")
                }
                TextButton(onClick = onOpenSettings) {
                    Text("設定を開く")
                }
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

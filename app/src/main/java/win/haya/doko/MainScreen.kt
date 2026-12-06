package win.haya.doko

import android.Manifest
import androidx.activity.compose.BackHandler
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val IMAGE_TOP_OFFSET_DEGREES = 0f

private fun formatDistance(meters: Float): String = if (meters < 1000f) {
    "${"%.0f".format(meters)} m"
} else {
    "${"%.2f".format(meters / 1000f)} km"
}

@Composable
internal fun MainScreen(
    viewModel: MainViewModel,
    updateCheckRequest: Int = 0
) {
    var screen by remember { mutableStateOf<AppScreen>(AppScreen.Main) }
    // チェーン店をお気に入り登録するときの確認（系列店すべて / この店舗のみ）
    var favoritePrompt by remember { mutableStateOf<ShopInfo?>(null) }

    // 端末の戻る操作でも、開いている画面をアニメーション付きで閉じる
    BackHandler(enabled = screen !is AppScreen.Main) {
        screen = AppScreen.Main
    }

    val requestFavorite: (ShopInfo) -> Unit = { shop ->
        if (viewModel.chainOf(shop) != null) {
            favoritePrompt = shop
        } else {
            viewModel.toggleFavorite(shop, chainWide = false)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // ホーム画面は常に下に描いたまま、開いた画面をアニメーションで重ねる
        MainScreenBody(
            viewModel = viewModel,
            updateCheckRequest = updateCheckRequest,
            onNavigate = { screen = it },
            onFavoriteRequest = requestFavorite
        )

        ScreenTransitionHost(screen = screen) { target ->
            when (target) {
                AppScreen.Main -> Unit

                AppScreen.Settings -> SettingsPage(
                    appSettings = viewModel.appSettings.value,
                    onSettingsChanged = { viewModel.updateSettings(it) },
                    onOpenFeedback = { screen = AppScreen.Feedback },
                    onOpenShopReport = { screen = AppScreen.ShopReport(null) },
                    onClose = { screen = AppScreen.Main }
                )

                AppScreen.Maps -> MapsScreen(
                    currentCoordinates = viewModel.currentCoordinates.value,
                    favorites = viewModel.favoriteLookup.value,
                    onFavoriteRequest = requestFavorite,
                    onReportShop = { shop -> screen = AppScreen.ShopReport(shop) },
                    onClose = { screen = AppScreen.Main }
                )

                AppScreen.Information -> InformationPage(
                    onClose = { screen = AppScreen.Main }
                )

                AppScreen.Feedback -> FeedbackPage(
                    onClose = { screen = AppScreen.Main }
                )

                AppScreen.Favorites -> FavoritesPage(
                    favorites = viewModel.favorites.value,
                    resolved = viewModel.resolvedFavorites.value,
                    onSelect = { favorite ->
                        viewModel.selectFavorite(favorite)
                        screen = AppScreen.Main
                    },
                    onRemove = { key -> viewModel.removeFavorite(key) },
                    onClose = { screen = AppScreen.Main }
                )

                AppScreen.Susutter -> SusutterPage(
                    currentCoordinates = viewModel.currentCoordinates.value,
                    onClose = { screen = AppScreen.Main }
                )

                is AppScreen.ShopReport -> ShopReportPage(
                    target = target.target,
                    currentCoordinates = viewModel.currentCoordinates.value,
                    onClose = { screen = AppScreen.Main }
                )
            }
        }
    }

    val promptShop = favoritePrompt
    val promptChain = promptShop?.let { viewModel.chainOf(it) }
    if (promptShop != null && promptChain != null) {
        val branchCount = viewModel.chainShopCount(promptChain)
        AlertDialog(
            onDismissRequest = { favoritePrompt = null },
            title = { Text("お気に入りに登録") },
            text = {
                Text(
                    "$promptChain はチェーン店です。系列店すべて（$branchCount 店舗）をまとめて登録しますか？" +
                        "\n\nまとめて登録すると、現在地から一番近い系列店が自動で表示されます。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.toggleFavorite(promptShop, chainWide = true)
                        favoritePrompt = null
                    }
                ) {
                    Text("系列店すべて")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.toggleFavorite(promptShop, chainWide = false)
                        favoritePrompt = null
                    }
                ) {
                    Text("この店舗のみ")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreenBody(
    viewModel: MainViewModel,
    updateCheckRequest: Int,
    onNavigate: (AppScreen) -> Unit,
    onFavoriteRequest: (ShopInfo) -> Unit
) {
    val context = LocalContext.current

    val appSettings by viewModel.appSettings
    val nearestShop by viewModel.nearestShop
    val nearestShops by viewModel.nearestShops
    val displayShop by viewModel.displayShop
    val displaySource by viewModel.displaySource
    val favoriteFirst by viewModel.favoriteFirst
    val favorites by viewModel.favorites
    val favoriteShops by viewModel.favoriteShops
    val resolvedFavorites by viewModel.resolvedFavorites
    val headingDegrees by viewModel.headingDegrees
    val isLoading by viewModel.isLoading
    val errorMessage by viewModel.errorMessage

    var selectedImageIndex by remember { mutableIntStateOf(0) }
    var splashFinished by rememberSaveable { mutableStateOf(false) }
    var titleMoved by rememberSaveable { mutableStateOf(false) }
    var updateState by remember { mutableStateOf<UpdateFlowState>(UpdateFlowState.Hidden) }

    // 方向表示に使うラーメン画像。タップで切り替える。
    val imageNames = remember {
        listOf("ramen", "gyoza", "miso", "shio", "tokusei_miso", "kara_miso")
    }
    val imageDrawableIds = remember(imageNames) {
        imageNames.map { resolveDrawableId(context, it) }.filter { it != 0 }
    }
    val currentDrawableId = remember(imageDrawableIds, selectedImageIndex) {
        if (imageDrawableIds.isNotEmpty()) imageDrawableIds[selectedImageIndex % imageDrawableIds.size] else 0
    }

    // 「Koko」表示・到着判定は店舗から 50m 固定。
    // 接近通知の距離設定とは独立している（通知だけ遠くまで出したい場合があるため）。
    val isWithinRadius = displayShop?.distanceMeters?.let { it <= KOKO_RADIUS_METERS } == true

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val hasPermission = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasPermission) {
            viewModel.onPermissionGranted()
        } else {
            viewModel.onPermissionDenied()
        }
    }

    val suffixText = when {
        displayShop == null -> "Doko?"
        isWithinRadius -> "Koko"
        else -> displayShop?.let { formatDistance(it.distanceMeters) } ?: "Doko?"
    }
    val emphasizeSuffix = displayShop != null && !isWithinRadius

    val isInitialLoading =
        isLoading && displayShop == null && errorMessage == null && hasLocationPermission(context)

    LaunchedEffect(isInitialLoading) {
        if (!isInitialLoading && !splashFinished) {
            delay(900)
            splashFinished = true
        }
    }

    LaunchedEffect(splashFinished) {
        if (BuildConfig.SELF_UPDATE_ENABLED &&
            splashFinished &&
            updateState == UpdateFlowState.Hidden &&
            UpdateCheckWorker.shouldRunAutoCheck(context)
        ) {
            delay(1200)
            val result = checkForUpdate(context)
            UpdateCheckWorker.markAutoCheckDone(context)
            if (result is UpdateFlowState.Available) {
                updateState = result
                // アプリ内で案内済みとして記録し、通知との重複を防ぐ
                UpdateCheckWorker.markVersionNotified(context, result.release.versionName)
            }
        }
    }

    // アップデート通知をタップして起動したときは、即座にアップデートを確認する
    LaunchedEffect(updateCheckRequest) {
        if (BuildConfig.SELF_UPDATE_ENABLED &&
            updateCheckRequest > 0 && updateState == UpdateFlowState.Hidden
        ) {
            val result = checkForUpdate(context)
            if (result is UpdateFlowState.Available) {
                updateState = result
                UpdateCheckWorker.markVersionNotified(context, result.release.versionName)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                AnimatedVisibility(
                    visible = splashFinished,
                    enter = fadeIn(animationSpec = tween(400))
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 64.dp, end = 64.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // スプラッシュのタイトルが上に移動し終わるまでは出さない
                                // （移動中の大きな文字と重なって二重に見えるのを防ぐ）
                                AnimatedVisibility(
                                    visible = titleMoved,
                                    enter = fadeIn(animationSpec = tween(300))
                                ) {
                                    TitleText(
                                        prefix = "Ramen is",
                                        suffix = suffixText,
                                        baseStyle = MaterialTheme.typography.headlineSmall,
                                        emphasizedStyle = MaterialTheme.typography.displayLarge,
                                        baseColor = MaterialTheme.colorScheme.onSurface,
                                        emphasizedColor = MaterialTheme.colorScheme.primary,
                                        emphasize = emphasizeSuffix
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.align(Alignment.CenterEnd),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                IconButton(onClick = { onNavigate(AppScreen.Maps) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Map,
                                        contentDescription = "地図"
                                    )
                                }
                                IconButton(onClick = { onNavigate(AppScreen.Susutter) }) {
                                    Icon(
                                        imageVector = Icons.Filled.AddPhotoAlternate,
                                        contentDescription = "Susutter"
                                    )
                                }
                                IconButton(onClick = { onNavigate(AppScreen.Information) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Info,
                                        contentDescription = "情報"
                                    )
                                }
                                IconButton(onClick = { onNavigate(AppScreen.Settings) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = "設定"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(innerPadding)
            ) {
                when {
                    !hasLocationPermission(context) -> {
                        PermissionRequestContent(
                            onRequestPermission = {
                                permissionLauncher.launch(
                                    buildList {
                                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }.toTypedArray()
                                )
                            }
                        )
                    }

                    isLoading && displayShop == null -> {
                        LoadingContent()
                    }

                    errorMessage != null -> {
                        ErrorContent(
                            message = errorMessage ?: "検索に失敗しました。",
                            onRetry = {
                                if (!hasLocationPermission(context)) {
                                    permissionLauncher.launch(
                                        buildList {
                                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }.toTypedArray()
                                    )
                                } else {
                                    viewModel.retryLocation()
                                }
                            }
                        )
                    }

                    displayShop != null -> {
                        val shop = displayShop ?: return@Scaffold
                        val arrowRotation = normalizeDegrees(
                            shop.bearingDegrees.toFloat() - headingDegrees + IMAGE_TOP_OFFSET_DEGREES
                        )

                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.weight(1f)) {
                                ShopContent(
                                    shop = shop,
                                    currentDrawableId = currentDrawableId,
                                    arrowRotation = arrowRotation,
                                    isWithinRadius = isWithinRadius,
                                    displaySource = displaySource,
                                    favoriteFirst = favoriteFirst,
                                    isFavorite = viewModel.isFavorite(shop),
                                    onImageClick = {
                                        if (imageDrawableIds.size > 1) {
                                            selectedImageIndex = (selectedImageIndex + 1) % imageDrawableIds.size
                                        }
                                    },
                                    onOpenMap = {
                                        openCoordinatesInMapApp(context, shop.coordinates, shop.name)
                                    },
                                    onToggleFavorite = { onFavoriteRequest(shop) },
                                    onSelectNearest = {
                                        viewModel.selectShop(null)
                                        viewModel.setFavoriteFirst(false)
                                    },
                                    onSelectFavoriteFirst = { viewModel.setFavoriteFirst(true) },
                                    onOpenFavorites = { onNavigate(AppScreen.Favorites) }
                                )
                            }
                            if (nearestShops.size > 1) {
                                var showNearby by remember { mutableStateOf(false) }
                                // リストは上へ伸び、ボタンは画面下に残る
                                AnimatedVisibility(
                                    visible = showNearby,
                                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
                                ) {
                                    NearbyShopsList(
                                        shops = nearestShops,
                                        selectedName = shop.name,
                                        onShopClick = { selected ->
                                            // タップした店舗の距離と方角をホーム画面に出す
                                            viewModel.selectShop(selected)
                                            showNearby = false
                                        },
                                        onOpenMap = { selected ->
                                            openCoordinatesInMapApp(context, selected.coordinates, selected.name)
                                        },
                                        onShopReport = { selected ->
                                            onNavigate(AppScreen.ShopReport(selected))
                                        },
                                        onShopFavorite = { selected -> onFavoriteRequest(selected) }
                                    )
                                }
                                OutlinedButton(
                                    onClick = { showNearby = !showNearby },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .padding(horizontal = 16.dp)
                                ) {
                                    Icon(
                                        imageVector = if (showNearby) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (showNearby) "近い店舗を閉じる" else "近い店舗を見る (${nearestShops.size}件)",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !splashFinished,
            enter = fadeIn(animationSpec = tween(500)),
            exit = fadeOut(animationSpec = tween(1200))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
        }

        AnimatedVisibility(
            visible = !titleMoved,
            enter = fadeIn(animationSpec = tween(500)),
            exit = fadeOut(animationSpec = tween(100))
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                val density = LocalDensity.current
                val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val targetOffsetY = with(density) {
                    -(maxHeight.toPx() / 2f) + (statusBarHeight.toPx() + 44.dp.toPx())
                }
                val offsetY = remember { Animatable(0f) }
                val textAlpha = remember { Animatable(1f) }

                LaunchedEffect(splashFinished) {
                    if (splashFinished && !titleMoved) {
                        offsetY.animateTo(targetOffsetY, tween(900))
                        textAlpha.animateTo(0f, tween(280))
                        titleMoved = true
                    }
                }

                TitleText(
                    prefix = "Ramen is",
                    suffix = suffixText,
                    baseStyle = MaterialTheme.typography.displayMedium,
                    emphasizedStyle = MaterialTheme.typography.displayLarge,
                    baseColor = Color.White,
                    emphasizedColor = Color.White,
                    emphasize = emphasizeSuffix,
                    modifier = Modifier
                        .offset { IntOffset(0, offsetY.value.toInt()) }
                        .alpha(textAlpha.value)
                        .padding(horizontal = 24.dp)
                )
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

@Composable
private fun ShopContent(
    shop: ShopInfo,
    currentDrawableId: Int,
    arrowRotation: Float,
    isWithinRadius: Boolean,
    displaySource: ShopDisplaySource,
    favoriteFirst: Boolean,
    isFavorite: Boolean,
    onImageClick: () -> Unit,
    onOpenMap: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectNearest: () -> Unit,
    onSelectFavoriteFirst: () -> Unit,
    onOpenFavorites: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 方向画像（方角が分かるように大きく表示する）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (isWithinRadius) {
                ArrivedCard(shop = shop)
            } else if (currentDrawableId != 0) {
                Image(
                    painter = painterResource(id = currentDrawableId),
                    contentDescription = "ラーメン店の方向",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .sizeIn(maxWidth = 480.dp, maxHeight = 480.dp)
                        .fillMaxSize()
                        .padding(8.dp)
                        .graphicsLayer {
                            rotationZ = arrowRotation
                        }
                        .clickable(onClick = onImageClick)
                )
            }
        }

        val sourceLabel = when (displaySource) {
            ShopDisplaySource.MANUAL -> "選択中の店舗"
            ShopDisplaySource.FAVORITE -> "お気に入りの店舗"
            ShopDisplaySource.NEAREST -> "最寄り店舗"
        }
        Text(
            text = if (isWithinRadius) {
                "目の前の店舗"
            } else {
                "$sourceLabel ・ 写真の上側がお店の方向"
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = shop.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(horizontal = 8.dp)
            )
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = if (isFavorite) "お気に入りから外す" else "お気に入りに登録",
                    tint = if (isFavorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            IconButton(onClick = onOpenFavorites) {
                Icon(
                    imageVector = Icons.Filled.List,
                    contentDescription = "お気に入り一覧"
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        CategoryChip(category = shop.category)

        Spacer(modifier = Modifier.height(12.dp))

        // 表示の切り替え（お気に入り優先 / 最寄り優先）。どちらもその場で切り替えられる。
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = favoriteFirst && displaySource != ShopDisplaySource.MANUAL,
                onClick = onSelectFavoriteFirst,
                label = { Text("お気に入り優先", style = MaterialTheme.typography.labelMedium) }
            )
            FilterChip(
                selected = !favoriteFirst || displaySource == ShopDisplaySource.MANUAL,
                onClick = onSelectNearest,
                label = { Text("最寄り優先", style = MaterialTheme.typography.labelMedium) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        FilledTonalButton(
            onClick = onOpenMap,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.LocationOn,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("地図で開く", style = MaterialTheme.typography.labelLarge)
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

/** 二郎系 / 家系 / 醤油 などのカテゴリを表す小さなチップ。 */
@Composable
internal fun CategoryChip(category: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = category,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

/** 店舗の 50m 以内に入ったときに出す「ここだ！」カード。 */
@Composable
private fun ArrivedCard(shop: ShopInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        ),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "ここだ！",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Text(
                text = shop.name,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun PermissionRequestContent(
    onRequestPermission: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Filled.LocationOn,
                    contentDescription = null,
                    modifier = Modifier
                        .size(64.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape
                        )
                        .padding(14.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "位置情報を許可してください",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "現在地から最寄りのラーメン店を探すために、位置情報を使用します。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("位置情報を許可して検索")
                }
            }
        }
    }
}

@Composable
private fun LoadingContent() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(modifier = Modifier.size(48.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "最寄り店舗を検索中...",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ErrorContent(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "エラー",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(onClick = onRetry) {
                    Text("再試行")
                }
            }
        }
    }
}

@Composable
private fun TitleText(
    prefix: String,
    suffix: String,
    baseStyle: TextStyle,
    emphasizedStyle: TextStyle,
    baseColor: Color,
    emphasizedColor: Color,
    emphasize: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = prefix,
            style = baseStyle,
            color = baseColor,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        AnimatedContent(
            targetState = suffix,
            transitionSpec = {
                (slideInVertically(
                    animationSpec = spring(stiffness = Spring.StiffnessLow),
                    initialOffsetY = { it }
                ) + fadeIn(animationSpec = tween(400)) +
                    scaleIn(
                        initialScale = 0.5f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    )) togetherWith
                    (slideOutVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessLow),
                        targetOffsetY = { -it }
                    ) + fadeOut(animationSpec = tween(400)) +
                        scaleOut(targetScale = 0.4f, animationSpec = tween(400)))
            },
            label = "suffix"
        ) { s ->
            Text(
                text = s,
                style = if (emphasize) emphasizedStyle else baseStyle,
                color = if (emphasize) emphasizedColor else baseColor,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 現在地から近い店舗を横スクロールで表示するリスト。 */
/**
 * 現在地から近い順の店舗リスト（最大 [ShopFinder] が返す件数）。
 *
 * 縦にスクロールするリストにして、件数が増えても店名が読めるようにしている。
 * 高さは抑えてあるので、開いたままでも方角の画像は隠れない。
 */
@Composable
private fun NearbyShopsList(
    shops: List<ShopInfo>,
    selectedName: String?,
    onShopClick: (ShopInfo) -> Unit,
    onOpenMap: (ShopInfo) -> Unit,
    onShopReport: (ShopInfo) -> Unit,
    onShopFavorite: (ShopInfo) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "近い店舗",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "近い順に ${shops.size} 件",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            itemsIndexed(
                items = shops,
                key = { _, shop -> "${shop.name}@${shop.coordinates.lat},${shop.coordinates.lon}" }
            ) { index, shop ->
                val selected = shop.name == selectedName
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onShopClick(shop) }
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(24.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = shop.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatDistance(shop.distanceMeters)} ・ ${shop.category} ・ ${bearingLabel(shop.bearingDegrees).removeSuffix("方向")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onShopFavorite(shop) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.StarBorder,
                            contentDescription = "${shop.name} をお気に入りに登録",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { onOpenMap(shop) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocationOn,
                            contentDescription = "${shop.name} を地図アプリで開く",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { onShopReport(shop) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "${shop.name} の情報を修正申請",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

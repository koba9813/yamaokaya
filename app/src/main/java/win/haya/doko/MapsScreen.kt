package win.haya.doko

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.io.File

/** 一度に立てるピンの上限。超えたときは近い順に間引く。 */
private const val MAX_MARKERS = 250

/** 検索結果の最大件数。 */
private const val SEARCH_RESULT_LIMIT = 8

private val DEFAULT_MAP_CENTER = Coordinates(36.5, 138.0)
private const val DEFAULT_ZOOM = 5.0
private const val CURRENT_LOCATION_ZOOM = 15.0
private const val SELECTED_ZOOM = 16.0

/**
 * 店舗を地図で探す画面。
 *
 * 地図を全面に置き、上に検索と絞り込み、右下に拡大縮小と現在地、
 * 下に選択中の店舗のカードを重ねる。お気に入りの店舗は星つきのピンで表示する。
 */
@Composable
internal fun MapsScreen(
    currentCoordinates: Coordinates?,
    favorites: FavoriteLookup,
    onFavoriteRequest: (ShopInfo) -> Unit,
    onReportShop: (ShopInfo) -> Unit,
    onAddShopAt: (Coordinates) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val currentLocationIcon =
        remember { ContextCompat.getDrawable(context, R.drawable.ic_map_current_location) }
    val selectedShopIcon =
        remember { ContextCompat.getDrawable(context, R.drawable.ic_map_shop_ring) }

    var mapView by remember { mutableStateOf<MapView?>(null) }
    // 地図に置いたピン（Compose の再描画には使わないので通常のリストで保持する）
    val activeMarkers = remember { arrayListOf<Marker>() }

    var refreshTick by remember { mutableIntStateOf(0) }
    var visibleCount by remember { mutableIntStateOf(0) }
    var isTruncated by remember { mutableStateOf(false) }
    var isLoadingMarkers by remember { mutableStateOf(true) }

    var selectedShop by remember { mutableStateOf<RegisteredShop?>(null) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var followLocation by remember { mutableStateOf(false) }
    var hasCentered by remember { mutableStateOf(false) }

    var currentLocationMarker by remember { mutableStateOf<Marker?>(null) }
    var selectedShopMarker by remember { mutableStateOf<Marker?>(null) }
    // 店舗カードの実測の高さ（地図上のボタンがカードに隠れないようにするため）
    var cardHeightPx by remember { mutableIntStateOf(0) }

    val categories = remember { ShopFinder.getCategories() }
    val density = LocalDensity.current
    val controlsBottomPadding = with(density) {
        (if (selectedShop != null) cardHeightPx + 24.dp.toPx() else 16.dp.toPx()).toDp()
    }

    fun shopInfoOf(shop: RegisteredShop): ShopInfo =
        ShopFinder.toShopInfo(shop, currentCoordinates ?: shop.coordinates)

    fun focusOn(shop: RegisteredShop) {
        selectedShop = shop
        searchOpen = false
        searchQuery = ""
    }

    // 最初の 1 回だけ現在地へ寄せる
    LaunchedEffect(currentCoordinates, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val location = currentCoordinates ?: return@LaunchedEffect
        if (hasCentered) return@LaunchedEffect
        view.post {
            view.controller.setZoom(CURRENT_LOCATION_ZOOM)
            view.controller.setCenter(GeoPoint(location.lat, location.lon))
        }
        hasCentered = true
    }

    // 現在地に追従する
    LaunchedEffect(currentCoordinates, followLocation, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val location = currentCoordinates ?: return@LaunchedEffect
        if (!followLocation) return@LaunchedEffect
        view.controller.animateTo(GeoPoint(location.lat, location.lon))
    }

    // 現在地を青い点で示す
    LaunchedEffect(currentCoordinates, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val location = currentCoordinates ?: return@LaunchedEffect
        val marker = currentLocationMarker ?: Marker(view).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = currentLocationIcon
            setOnMarkerClickListener { _, _ -> false }
        }
        marker.position = GeoPoint(location.lat, location.lon)
        if (currentLocationMarker == null) {
            view.overlays.add(marker)
            currentLocationMarker = marker
        }
        view.invalidate()
    }

    // 選択中の店舗を円で囲み、地図の中央へ寄せる
    LaunchedEffect(selectedShop, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val shop = selectedShop
        if (shop == null) {
            selectedShopMarker?.let { view.overlays.remove(it) }
            selectedShopMarker = null
            view.invalidate()
            return@LaunchedEffect
        }

        val marker = selectedShopMarker ?: Marker(view).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = selectedShopIcon
            setOnMarkerClickListener { _, _ -> false }
        }
        marker.position = GeoPoint(shop.coordinates.lat, shop.coordinates.lon)
        if (selectedShopMarker == null) {
            view.overlays.add(marker)
            selectedShopMarker = marker
        }
        view.controller.animateTo(GeoPoint(shop.coordinates.lat, shop.coordinates.lon))
        if (view.zoomLevelDouble < SELECTED_ZOOM) view.controller.setZoom(SELECTED_ZOOM)
        view.invalidate()
    }

    // 地図の移動・ズームが落ち着いてからピンを更新する
    LaunchedEffect(refreshTick, mapView, selectedCategory, favoritesOnly) {
        val view = mapView ?: return@LaunchedEffect
        delay(220)
        isLoadingMarkers = true

        val bounds = view.boundingBox
        val found = ShopFinder.findShopsInBounds(
            bounds = ShopBounds(
                minLat = bounds.latSouth,
                minLon = bounds.lonWest,
                maxLat = bounds.latNorth,
                maxLon = bounds.lonEast
            ),
            limit = MAX_MARKERS,
            category = selectedCategory
        )
        val shops = if (favoritesOnly) {
            found.filter { favorites.contains(it.name, it.coordinates) }
        } else {
            found
        }

        view.overlays.removeAll(activeMarkers)
        activeMarkers.clear()
        shops.forEach { shop ->
            // Drawable を使い回すと各ピンの当たり判定の矩形が上書きされてしまうため、1 本ずつ複製する
            val isFavorite = favorites.contains(shop.name, shop.coordinates)
            val marker = Marker(view).apply {
                position = GeoPoint(shop.coordinates.lat, shop.coordinates.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = ContextCompat.getDrawable(
                    context,
                    if (isFavorite) R.drawable.ic_map_pin_favorite else R.drawable.ic_map_pin
                )?.mutate()
                title = shop.name
                setOnMarkerClickListener { _, _ ->
                    selectedShop = shop
                    true
                }
            }
            view.overlays.add(marker)
            activeMarkers.add(marker)
        }
        view.invalidate()

        visibleCount = shops.size
        isTruncated = found.size >= MAX_MARKERS && !favoritesOnly
        isLoadingMarkers = false
    }

    DisposableEffect(mapView) {
        val view = mapView
        view?.onResume()
        onDispose {
            // onDetach() は呼ばない。画面遷移の途中で呼ばれると osmdroid が内部の
            // MapViewRepository を破棄してしまい、以降のピン生成が NPE になる。
            view?.onPause()
        }
    }

    val searchResults = remember(searchQuery, currentCoordinates) {
        ShopFinder.searchByName(
            query = searchQuery,
            current = currentCoordinates,
            limit = SEARCH_RESULT_LIMIT
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                configureOsmdroid(viewContext)
                val initial = currentCoordinates ?: DEFAULT_MAP_CENTER
                val initialZoom =
                    if (currentCoordinates != null) CURRENT_LOCATION_ZOOM else DEFAULT_ZOOM
                MapView(viewContext).apply {
                    // 既定ではウィンドウから外れた時点で内部リポジトリを破棄してしまい、
                    // 画面遷移中に detach/attach されると以降のピン生成が NPE になる
                    setDestroyMode(false)
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    // osmdroid 標準の拡大・縮小ボタンは、右下に自前で置いたボタンと重複するため消す
                    setBuiltInZoomControls(false)
                    setUseDataConnection(true)
                    // 何も無い所をタップしたら店舗カードを閉じる（ピンのタップはピンが受け取る）
                    // 長押しした場所は、その場で店舗を追加できるようにする
                    overlays.add(
                        0,
                        MapEventsOverlay(object : MapEventsReceiver {
                            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                                selectedShop = null
                                return false
                            }

                            override fun longPressHelper(p: GeoPoint): Boolean {
                                selectedShop = null
                                onAddShopAt(Coordinates(p.latitude, p.longitude))
                                return true
                            }
                        })
                    )
                    // レイアウト前はズーム変更が反映されないことがあるため、初回レイアウト後に適用する
                    post {
                        controller.setZoom(initialZoom)
                        controller.setCenter(GeoPoint(initial.lat, initial.lon))
                    }
                    addMapListener(
                        DelayedMapListener(
                            object : MapListener {
                                override fun onScroll(event: ScrollEvent?): Boolean {
                                    refreshTick++
                                    return false
                                }

                                override fun onZoom(event: ZoomEvent?): Boolean {
                                    refreshTick++
                                    return false
                                }
                            },
                            200
                        )
                    )
                    onResume()
                }.also { view ->
                    mapView = view
                    refreshTick++
                }
            }
        )

        // 上: 戻る・検索・カテゴリ
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    // 半透明の surface は contentColorFor が効かず、矢印が黒く沈むため明示する
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 3.dp,
                    shadowElevation = 3.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "閉じる"
                        )
                    }
                }

                SearchField(
                    modifier = Modifier.weight(1f),
                    searchOpen = searchOpen,
                    searchQuery = searchQuery,
                    onOpenSearch = { searchOpen = true },
                    onQueryChange = { searchQuery = it },
                    onCloseSearch = {
                        searchOpen = false
                        searchQuery = ""
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            CategoryFilterRow(
                categories = categories,
                selectedCategory = selectedCategory,
                favoritesOnly = favoritesOnly,
                onSelectAll = {
                    selectedCategory = null
                    favoritesOnly = false
                },
                onSelectCategory = { category ->
                    selectedCategory = if (selectedCategory == category) null else category
                },
                onToggleFavorites = { favoritesOnly = !favoritesOnly }
            )

            if (searchOpen && searchQuery.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                SearchResults(
                    results = searchResults,
                    onSelect = { shop -> focusOn(shop) }
                )
            }
        }

        // 左下: 件数・出典（カードが開いているときはカードの上へ）
        MapStatus(
            visibleCount = visibleCount,
            isTruncated = isTruncated,
            isLoading = isLoadingMarkers,
            category = selectedCategory,
            favoritesOnly = favoritesOnly,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = controlsBottomPadding)
        )

        // 右下: 拡大 / 縮小 / 現在地へ（縦にまとめる）
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = controlsBottomPadding),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ZoomControls(
                onZoomIn = {
                    mapView?.controller?.zoomIn()
                    refreshTick++
                },
                onZoomOut = {
                    mapView?.controller?.zoomOut()
                    refreshTick++
                }
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 3.dp,
                shadowElevation = 3.dp
            ) {
                IconButton(
                    onClick = {
                        followLocation = !followLocation
                        if (followLocation) {
                            currentCoordinates?.let { location ->
                                mapView?.controller?.animateTo(GeoPoint(location.lat, location.lon))
                            }
                        }
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MyLocation,
                        contentDescription = if (followLocation) {
                            "現在地への追従をやめる"
                        } else {
                            "現在地に追従する"
                        },
                        tint = if (followLocation) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }

        if (visibleCount == 0 && !isLoadingMarkers) {
            EmptyMapHint(
                favoritesOnly = favoritesOnly,
                hasFilter = selectedCategory != null || favoritesOnly,
                onClearFilter = {
                    selectedCategory = null
                    favoritesOnly = false
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp)
            )
        }

        selectedShop?.let { shop ->
            ShopSheet(
                shop = shop,
                distanceMeters = currentCoordinates?.let {
                    calculateDistanceMeters(it, shop.coordinates)
                },
                bearingDegrees = currentCoordinates?.let {
                    calculateBearing(it, shop.coordinates)
                },
                isFavorite = favorites.contains(shop.name, shop.coordinates),
                onOpenMap = {
                    openCoordinatesInMapApp(context, shop.coordinates, shop.name)
                },
                onFavorite = { onFavoriteRequest(shopInfoOf(shop)) },
                onReport = { onReportShop(shopInfoOf(shop)) },
                onCenter = {
                    mapView?.controller?.animateTo(
                        GeoPoint(shop.coordinates.lat, shop.coordinates.lon)
                    )
                    if ((mapView?.zoomLevelDouble ?: 0.0) < SELECTED_ZOOM) {
                        mapView?.controller?.setZoom(SELECTED_ZOOM)
                    }
                },
                onClose = { selectedShop = null },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .onSizeChanged { cardHeightPx = it.height }
            )
        }
    }
}

/** 地図の上に浮かせる検索フィールド（タップで展開する）。 */
@Composable
private fun SearchField(
    searchOpen: Boolean,
    searchQuery: String,
    onOpenSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        if (searchOpen) {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                placeholder = { Text("店舗名で検索") },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {}),
                trailingIcon = {
                    IconButton(onClick = onCloseSearch) {
                        Icon(Icons.Filled.Close, contentDescription = "検索をやめる")
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                )
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSearch)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "店舗名で検索",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 地図の上に浮かせるカテゴリの絞り込みチップ。 */
@Composable
private fun CategoryFilterRow(
    categories: List<String>,
    selectedCategory: String?,
    favoritesOnly: Boolean,
    onSelectAll: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onToggleFavorites: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedCategory == null && !favoritesOnly,
            onClick = onSelectAll,
            label = { Text("すべて") },
            colors = mapChipColors()
        )
        categories.forEach { category ->
            FilterChip(
                selected = selectedCategory == category,
                onClick = { onSelectCategory(category) },
                label = { Text(category) },
                colors = mapChipColors()
            )
        }
        FilterChip(
            selected = favoritesOnly,
            onClick = onToggleFavorites,
            label = { Text("お気に入り") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = mapChipColors()
        )
    }
}

/** 地図の上でも読めるようにしたチップの配色。 */
@Composable
private fun mapChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
    labelColor = MaterialTheme.colorScheme.onSurface,
    iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
)

/** 検索結果の一覧。 */
@Composable
private fun SearchResults(
    results: List<RegisteredShop>,
    onSelect: (RegisteredShop) -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp),
        shape = RoundedCornerShape(20.dp)
    ) {
        if (results.isEmpty()) {
            Text(
                text = "該当する店舗が見つかりません",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        } else {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                results.forEach { shop ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(shop) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = shop.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = shop.category,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }
}

/** 拡大・縮小（右側にまとめた縦並びのボタン）。 */
@Composable
private fun ZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.width(48.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = onZoomIn, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Add, contentDescription = "拡大")
            }
            // HorizontalDivider は既定で fillMaxWidth のため、幅を明示する
            HorizontalDivider(
                modifier = Modifier.width(28.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            )
            IconButton(onClick = onZoomOut, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Remove, contentDescription = "縮小")
            }
        }
    }
}

/** 表示件数・絞り込み状態・出典。 */
@Composable
private fun MapStatus(
    visibleCount: Int,
    isTruncated: Boolean,
    isLoading: Boolean,
    category: String?,
    favoritesOnly: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = buildString {
                        append("この範囲に $visibleCount 店舗")
                        val filters = buildList {
                            category?.let { add(it) }
                            if (favoritesOnly) add("お気に入り")
                        }
                        if (filters.isNotEmpty()) append("（${filters.joinToString("・")}）")
                        if (isTruncated) append(" 近い順に $MAX_MARKERS 件")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Text(
            text = "© OpenStreetMap contributors",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/** 表示できる店舗が無いときの案内。 */
@Composable
private fun EmptyMapHint(
    favoritesOnly: Boolean,
    hasFilter: Boolean,
    onClearFilter: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (favoritesOnly) {
                    "この範囲にお気に入りの店舗がありません"
                } else {
                    "この範囲にラーメン店が見つかりません"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "地図を縮小するか、絞り込みを変えてみてください。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "この場所の店舗を登録するには、地図を長押しします。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (hasFilter) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onClearFilter) {
                    Text("絞り込みを解除")
                }
            }
        }
    }
}

/** 選択中の店舗のカード。 */
@Composable
private fun ShopSheet(
    shop: RegisteredShop,
    distanceMeters: Float?,
    bearingDegrees: Double?,
    isFavorite: Boolean,
    onOpenMap: () -> Unit,
    onFavorite: () -> Unit,
    onReport: () -> Unit,
    onCenter: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = shop.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryChip(category = shop.category)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = buildString {
                                if (distanceMeters != null) {
                                    append(formatDistanceText(distanceMeters))
                                    if (bearingDegrees != null) {
                                        append(" ・ ")
                                        append(bearingLabel(bearingDegrees))
                                    }
                                } else {
                                    append("現在地を取得すると距離と方角を表示します")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "カードを閉じる")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onOpenMap, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Filled.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("地図アプリ")
                }
                FilledTonalButton(onClick = onFavorite) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isFavorite) "登録済み" else "お気に入り")
                }
            }

            Row(
                modifier = Modifier.padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = onCenter) {
                    Icon(
                        imageVector = Icons.Filled.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("地図の中心へ", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onReport) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("情報の誤りを申請", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** osmdroid の保存先と User-Agent を設定する（外部ストレージは使わない）。 */
internal fun configureOsmdroid(context: android.content.Context) {
    Configuration.getInstance().apply {
        userAgentValue = "RamenIsDoko/${BuildConfig.VERSION_NAME} ($GITHUB_REPO_URL)"
        // 既定では外部ストレージを使うため、アプリ専用のキャッシュへ向ける
        osmdroidBasePath = File(context.cacheDir, "osmdroid")
        osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
    }
}

/** 方角を 8 方位の日本語にする（Maps の店舗カードとホームの近い店舗リストで共用）。 */
internal fun bearingLabel(degrees: Double): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val index = ((((degrees % 360) + 360) % 360) / 45.0).toInt() % 8
    return "${directions[index]}方向"
}

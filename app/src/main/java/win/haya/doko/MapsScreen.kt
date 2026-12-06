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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File

/** 一度に立てるピンの上限。超えたときは近い順に間引く。 */
private const val MAX_MARKERS = 250

/** 検索結果の最大件数。 */
private const val SEARCH_RESULT_LIMIT = 8

private val DEFAULT_MAP_CENTER = Coordinates(36.5, 138.0)
private const val DEFAULT_ZOOM = 5.0
private const val CURRENT_LOCATION_ZOOM = 15.0
private const val SELECTED_ZOOM = 16.0

/** 現在地・選択中の店舗を示す円の半径（m）。 */
private const val CURRENT_LOCATION_RADIUS_METERS = 30.0
private const val SELECTED_SHOP_RADIUS_METERS = 25.0

/**
 * 店舗を地図で探す画面。
 *
 * 地図を全面に置き、上に検索と絞り込み、右下に拡大縮小と現在地、
 * 下に選択中の店舗のカードを重ねる。お気に入りの店舗は星つきのピンで表示する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapsScreen(
    currentCoordinates: Coordinates?,
    favorites: FavoriteLookup,
    onFavoriteRequest: (ShopInfo) -> Unit,
    onReportShop: (ShopInfo) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val pinIcon = remember { ContextCompat.getDrawable(context, R.drawable.ic_map_pin) }
    val favoritePinIcon = remember { ContextCompat.getDrawable(context, R.drawable.ic_map_pin_favorite) }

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
    var filterSheetOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var followLocation by remember { mutableStateOf(false) }
    var hasCentered by remember { mutableStateOf(false) }

    var currentLocationCircle by remember { mutableStateOf<Polygon?>(null) }
    var selectedShopCircle by remember { mutableStateOf<Polygon?>(null) }

    val categories = remember { ShopFinder.getCategories() }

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

    // 現在地を円で示す
    LaunchedEffect(currentCoordinates, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val location = currentCoordinates ?: return@LaunchedEffect
        val circle = currentLocationCircle ?: Polygon(view).apply {
            fillColor = 0x332196F3
            outlinePaint.color = 0x882196F3.toInt()
            outlinePaint.strokeWidth = 2f
            setOnClickListener { _, _, _ -> false }
        }
        circle.points = Polygon.pointsAsCircle(
            GeoPoint(location.lat, location.lon),
            CURRENT_LOCATION_RADIUS_METERS
        )
        if (currentLocationCircle == null) {
            view.overlays.add(0, circle)
            currentLocationCircle = circle
        }
        view.invalidate()
    }

    // 選択中の店舗を円で囲み、地図の中央へ寄せる
    LaunchedEffect(selectedShop, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val shop = selectedShop
        if (shop == null) {
            selectedShopCircle?.let { view.overlays.remove(it) }
            selectedShopCircle = null
            view.invalidate()
            return@LaunchedEffect
        }

        val border = selectedShopCircle ?: Polygon(view).apply {
            fillColor = 0x33D71920
            outlinePaint.color = 0xCCD71920.toInt()
            outlinePaint.strokeWidth = 3f
            setOnClickListener { _, _, _ -> false }
        }
        border.points = Polygon.pointsAsCircle(
            GeoPoint(shop.coordinates.lat, shop.coordinates.lon),
            SELECTED_SHOP_RADIUS_METERS
        )
        if (selectedShopCircle == null) {
            view.overlays.add(border)
            selectedShopCircle = border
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
            val marker = Marker(view).apply {
                position = GeoPoint(shop.coordinates.lat, shop.coordinates.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = if (favorites.contains(shop.name, shop.coordinates)) favoritePinIcon else pinIcon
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
            view?.onPause()
            view?.onDetach()
        }
    }

    val searchResults = remember(searchQuery, currentCoordinates) {
        ShopFinder.searchByName(
            query = searchQuery,
            current = currentCoordinates,
            limit = SEARCH_RESULT_LIMIT
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Maps",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "閉じる"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            followLocation = !followLocation
                            if (followLocation) {
                                currentCoordinates?.let { location ->
                                    mapView?.controller?.animateTo(GeoPoint(location.lat, location.lon))
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = if (followLocation) "現在地への追従をやめる" else "現在地に追従する",
                            tint = if (followLocation) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    configureOsmdroid(viewContext)
                    val initial = currentCoordinates ?: DEFAULT_MAP_CENTER
                    val initialZoom =
                        if (currentCoordinates != null) CURRENT_LOCATION_ZOOM else DEFAULT_ZOOM
                    MapView(viewContext).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        setUseDataConnection(true)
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

            // 上: 検索と絞り込み
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                SearchAndFilterRow(
                    searchOpen = searchOpen,
                    searchQuery = searchQuery,
                    filterActive = selectedCategory != null || favoritesOnly,
                    onOpenSearch = { searchOpen = true },
                    onQueryChange = { searchQuery = it },
                    onCloseSearch = {
                        searchOpen = false
                        searchQuery = ""
                    },
                    onOpenFilter = { filterSheetOpen = true }
                )

                if (searchOpen && searchQuery.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SearchResults(
                        results = searchResults,
                        onSelect = { shop -> focusOn(shop) }
                    )
                }
            }

            // 右上: 拡大 / 縮小
            ZoomControls(
                onZoomIn = {
                    mapView?.controller?.zoomIn()
                    refreshTick++
                },
                onZoomOut = {
                    mapView?.controller?.zoomOut()
                    refreshTick++
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp)
            )

            // 左下: 件数・出典
            MapStatus(
                visibleCount = visibleCount,
                isTruncated = isTruncated,
                isLoading = isLoadingMarkers,
                category = selectedCategory,
                favoritesOnly = favoritesOnly,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = if (selectedShop != null) 236.dp else 16.dp)
            )

            // 右下: 現在地へ
            FloatingActionButton(
                onClick = {
                    val location = currentCoordinates ?: return@FloatingActionButton
                    followLocation = false
                    mapView?.controller?.animateTo(GeoPoint(location.lat, location.lon))
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = if (selectedShop != null) 236.dp else 16.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.MyLocation,
                    contentDescription = "現在地へ"
                )
            }

            if (visibleCount == 0 && !isLoadingMarkers) {
                EmptyMapHint(
                    favoritesOnly = favoritesOnly,
                    hasFilter = selectedCategory != null || favoritesOnly,
                    onOpenFilter = { filterSheetOpen = true },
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
                )
            }
        }
    }

    if (filterSheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { filterSheetOpen = false },
            sheetState = sheetState
        ) {
            FilterSheetContent(
                categories = categories,
                selectedCategory = selectedCategory,
                favoritesOnly = favoritesOnly,
                onSelectCategory = { selectedCategory = it },
                onFavoritesOnlyChange = { favoritesOnly = it },
                onClose = { filterSheetOpen = false }
            )
        }
    }
}

/** 上部の検索フィールドと絞り込みボタン。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchAndFilterRow(
    searchOpen: Boolean,
    searchQuery: String,
    filterActive: Boolean,
    onOpenSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    onOpenFilter: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            shadowElevation = 3.dp
        ) {
            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    placeholder = { Text("店舗名で検索") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {}),
                    trailingIcon = {
                        IconButton(onClick = onCloseSearch) {
                            Icon(Icons.Filled.Close, contentDescription = "検索をやめる")
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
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

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = if (filterActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
            tonalElevation = 3.dp,
            shadowElevation = 3.dp
        ) {
            IconButton(onClick = onOpenFilter) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = "絞り込み",
                    tint = if (filterActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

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

/** 拡大・縮小。 */
@Composable
private fun ZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        Column {
            IconButton(onClick = onZoomIn) {
                Icon(Icons.Filled.Add, contentDescription = "拡大")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            IconButton(onClick = onZoomOut) {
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
    onOpenFilter: () -> Unit,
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
            if (hasFilter) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onOpenFilter) {
                    Text("絞り込みを変更")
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

/** 絞り込みシート。 */
@Composable
private fun FilterSheetContent(
    categories: List<String>,
    selectedCategory: String?,
    favoritesOnly: Boolean,
    onSelectCategory: (String?) -> Unit,
    onFavoritesOnlyChange: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Text(
            text = "絞り込み",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "カテゴリ",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        // Chip は折り返せないため、横スクロールで並べる
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = { Text("すべて") }
            )
            categories.forEach { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = { onSelectCategory(category) },
                    label = { Text(category) }
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "お気に入りだけ表示",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "星つきのピンだけを地図に出します",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = favoritesOnly,
                onCheckedChange = onFavoritesOnlyChange
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onClose,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("地図に戻る")
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** osmdroid の保存先と User-Agent を設定する（外部ストレージは使わない）。 */
private fun configureOsmdroid(context: android.content.Context) {
    Configuration.getInstance().apply {
        userAgentValue = "RamenIsDoko/${BuildConfig.VERSION_NAME} ($GITHUB_REPO_URL)"
        // 既定では外部ストレージを使うため、アプリ専用のキャッシュへ向ける
        osmdroidBasePath = File(context.cacheDir, "osmdroid")
        osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
    }
}

/** 方角を 8 方位の日本語にする。 */
private fun bearingLabel(degrees: Double): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val index = ((((degrees % 360) + 360) % 360) / 45.0).toInt() % 8
    return "${directions[index]}方向"
}

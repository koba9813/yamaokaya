package win.haya.doko

import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Marker
import java.io.File

/** 現在地が取れていないときに表示する位置（日本全体が見える範囲）。 */
private val DEFAULT_MAP_CENTER = Coordinates(36.5, 138.0)
private const val DEFAULT_ZOOM = 5.0
private const val CURRENT_LOCATION_ZOOM = 15.0

/** 一度に地図へ置くピンの上限。密集地でも動作を軽く保つ。 */
/** 現在地・選択中の店舗を示す円の半径（m）。 */
private const val CURRENT_LOCATION_RADIUS_METERS = 30.0
private const val SELECTED_SHOP_RADIUS_METERS = 25.0

/** ピンを選んだときに寄せるズーム。 */
private const val SELECTED_ZOOM = 16.0

private const val MAX_MARKERS = 250

/**
 * 登録店舗を地図で見るページ。
 *
 * OpenStreetMap のタイルを osmdroid で表示し、自由にパン・ズームできる。
 * 表示範囲に入っている店舗にだけピンを立てる（タイルの取得のみ通信する）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapsScreen(
    currentCoordinates: Coordinates?,
    isFavorite: (ShopInfo) -> Boolean,
    onFavoriteRequest: (ShopInfo) -> Unit,
    onReportShop: (ShopInfo) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val pinIcon = remember { ContextCompat.getDrawable(context, R.drawable.ic_map_pin) }

    var mapView by remember { mutableStateOf<MapView?>(null) }
    // 地図に置いたピン（Compose の再描画には使わないので通常のリストで保持する）
    val activeMarkers = remember { arrayListOf<Marker>() }
    var refreshTick by remember { mutableIntStateOf(0) }
    var visibleCount by remember { mutableIntStateOf(0) }
    var isTruncated by remember { mutableStateOf(false) }
    var selectedShop by remember { mutableStateOf<RegisteredShop?>(null) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    val categories = remember { ShopFinder.getCategories() }
    var hasCentered by remember { mutableStateOf(false) }
    // 現在地と選択中の店舗を地図上で強調する
    var currentLocationCircle by remember { mutableStateOf<Polygon?>(null) }
    var selectedShopCircle by remember { mutableStateOf<Polygon?>(null) }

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

    // 現在地を円で示す（動くたびに位置を更新する）
    LaunchedEffect(currentCoordinates, mapView) {
        val view = mapView ?: return@LaunchedEffect
        val location = currentCoordinates ?: return@LaunchedEffect
        val circle = currentLocationCircle ?: Polygon(view).apply {
            fillColor = 0x332196F3
            outlinePaint.color = 0x882196F3.toInt()
            outlinePaint.strokeWidth = 2f.toInt().toFloat()
            setOnClickListener { _, _, _ -> false }
        }
        circle.points = Polygon.pointsAsCircle(GeoPoint(location.lat, location.lon), CURRENT_LOCATION_RADIUS_METERS)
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
            outlinePaint.strokeWidth = 3f.toInt().toFloat()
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
        // カードで隠れないよう、少し下を中心にする
        view.controller.animateTo(GeoPoint(shop.coordinates.lat, shop.coordinates.lon))
        if (view.zoomLevelDouble < SELECTED_ZOOM) view.controller.setZoom(SELECTED_ZOOM)
        view.invalidate()
    }

    // 地図の移動・ズームが落ち着いてからピンを更新する
    LaunchedEffect(refreshTick, mapView, selectedCategory) {
        val view = mapView ?: return@LaunchedEffect
        delay(220)

        val bounds = view.boundingBox
        val shops = ShopFinder.findShopsInBounds(
            bounds = ShopBounds(
                minLat = bounds.latSouth,
                minLon = bounds.lonWest,
                maxLat = bounds.latNorth,
                maxLon = bounds.lonEast
            ),
            limit = MAX_MARKERS,
            category = selectedCategory
        )

        view.overlays.removeAll(activeMarkers)
        activeMarkers.clear()
        val newMarkers = shops.map { shop ->
            Marker(view).apply {
                position = GeoPoint(shop.coordinates.lat, shop.coordinates.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = pinIcon
                title = shop.name
                setOnMarkerClickListener { _, _ ->
                    selectedShop = shop
                    true
                }
            }
        }
        view.overlays.addAll(newMarkers)
        activeMarkers.addAll(newMarkers)
        view.invalidate()

        visibleCount = shops.size
        isTruncated = shops.size >= MAX_MARKERS
    }

    DisposableEffect(mapView) {
        val view = mapView
        view?.onResume()
        onDispose {
            view?.onPause()
            view?.onDetach()
        }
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
                }
            )
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // カテゴリで絞り込み（すべて / 二郎系 / 家系 / 醤油 など）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = {
                            selectedCategory = null
                            selectedShop = null
                        },
                        label = { Text("すべて") }
                    )
                    categories.forEach { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = {
                                selectedCategory = category
                                selectedShop = null
                            },
                            label = { Text(category) }
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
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
                                // レイアウト前はズーム変更が反映されないことがあるため、
                                // 初回レイアウト後にあらためて中心とズームを適用する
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

                    // 出典表示（ODbL / タイル利用条件）
                    Text(
                        text = "© OpenStreetMap contributors",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .background(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                                shape = RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = buildString {
                                append("この範囲に $visibleCount 店舗")
                                if (isTruncated) append("（近い順に $MAX_MARKERS 件）")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .background(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                    shape = RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                mapView?.controller?.zoomIn()
                                refreshTick++
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "拡大"
                            )
                        }
                        SmallFloatingActionButton(
                            onClick = {
                                mapView?.controller?.zoomOut()
                                refreshTick++
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = "縮小"
                            )
                        }
                        FloatingActionButton(
                            onClick = {
                                val location = currentCoordinates ?: return@FloatingActionButton
                                mapView?.controller?.animateTo(GeoPoint(location.lat, location.lon))
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MyLocation,
                                contentDescription = "現在地へ"
                            )
                        }
                    }
                }

                selectedShop?.let { shop ->
                    SelectedShopCard(
                        shop = shop,
                        distanceMeters = currentCoordinates?.let {
                            calculateDistanceMeters(it, shop.coordinates)
                        },
                        bearingDegrees = currentCoordinates?.let {
                            calculateBearing(it, shop.coordinates)
                        },
                        onOpenMap = {
                            openCoordinatesInMapApp(context, shop.coordinates, shop.name)
                        },
                        isFavorite = isFavorite(
                            ShopInfo(
                                name = shop.name,
                                coordinates = shop.coordinates,
                                distanceMeters = 0f,
                                bearingDegrees = 0.0,
                                category = shop.category
                            )
                        ),
                        onFavorite = {
                            onFavoriteRequest(
                                ShopInfo(
                                    name = shop.name,
                                    coordinates = shop.coordinates,
                                    distanceMeters = currentCoordinates?.let {
                                        calculateDistanceMeters(it, shop.coordinates)
                                    } ?: 0f,
                                    bearingDegrees = currentCoordinates?.let {
                                        calculateBearing(it, shop.coordinates)
                                    } ?: 0.0,
                                    category = shop.category
                                )
                            )
                        },
                        onReport = {
                            onReportShop(
                                ShopInfo(
                                    name = shop.name,
                                    coordinates = shop.coordinates,
                                    distanceMeters = currentCoordinates?.let {
                                        calculateDistanceMeters(it, shop.coordinates)
                                    } ?: 0f,
                                    bearingDegrees = currentCoordinates?.let {
                                        calculateBearing(it, shop.coordinates)
                                    } ?: 0.0,
                                    category = shop.category
                                )
                            )
                        },
                        onClose = { selectedShop = null }
                    )
                }
            }
        }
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

@Composable
private fun SelectedShopCard(
    shop: RegisteredShop,
    distanceMeters: Float?,
    bearingDegrees: Double?,
    isFavorite: Boolean,
    onOpenMap: () -> Unit,
    onFavorite: () -> Unit,
    onReport: () -> Unit,
    onClose: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = shop.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = shop.category,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = buildString {
                    if (distanceMeters != null) {
                        append(formatDistanceLabel(distanceMeters))
                        if (bearingDegrees != null) {
                            append(" ・ ")
                            append(bearingLabel(bearingDegrees))
                        }
                    } else {
                        append("現在地を取得すると距離と方角を表示します")
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenMap) {
                    Icon(
                        imageVector = Icons.Filled.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("地図アプリで開く")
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
                FilledTonalButton(onClick = onClose) {
                    Text("閉じる")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(onClick = onReport) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("情報の誤りを申請")
            }
        }
    }
}

/** 距離の表示（1km 未満は m、それ以上は km）。 */
private fun formatDistanceLabel(meters: Float): String = if (meters < 1_000f) {
    "${"%.0f".format(meters)} m"
} else {
    "${"%.2f".format(meters / 1_000f)} km"
}

/** 方角を 8 方位の日本語にする。 */
private fun bearingLabel(degrees: Double): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val index = ((((degrees % 360) + 360) % 360) / 45.0).toInt() % 8
    return "${directions[index]}方向"
}

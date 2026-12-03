package win.haya.doko

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 地図の表示半径（メートル）。外側のリングがこの距離になる。 */
private val MAP_RADIUS_OPTIONS_METERS = listOf(500f, 1_000f, 3_000f, 10_000f, 30_000f)

/** 一度に描画する店舗の上限（密集地でも描画が重くならないようにする）。 */
private const val MAX_RENDERED_SHOPS = 400

/**
 * 経度緯度と、現在地からの東西・南北オフセット（メートル）の相互変換。
 *
 * 表示範囲が数十 km までなので、平面近似で十分な精度が出る。
 */
internal object MapProjection {

    /** 緯度 1 度あたりの距離（メートル）。 */
    const val METERS_PER_DEGREE_LAT = 111_320.0

    /** その緯度における経度 1 度あたりの距離（メートル）。 */
    fun metersPerDegreeLon(latDegrees: Double): Double =
        METERS_PER_DEGREE_LAT * cos(Math.toRadians(latDegrees))

    /** [center] から見た [target] の東西（東が正）・南北（北が正）オフセット。 */
    fun offsetMeters(center: Coordinates, target: Coordinates): Pair<Double, Double> {
        val east = (target.lon - center.lon) * metersPerDegreeLon(center.lat)
        val north = (target.lat - center.lat) * METERS_PER_DEGREE_LAT
        return east to north
    }

    /** オフセット（メートル）から緯度経度を求める。 */
    fun fromOffset(center: Coordinates, eastMeters: Double, northMeters: Double): Coordinates =
        Coordinates(
            lat = center.lat + northMeters / METERS_PER_DEGREE_LAT,
            lon = center.lon + eastMeters / metersPerDegreeLon(center.lat)
        )
}

/**
 * 登録店舗を「地図」として見るページ。
 *
 * 地図タイルは使わず、現在地を中心にした同心円と店舗のドットで方角と距離を示す。
 * オフラインで動作し、実行時に位置情報を外部へ送信しない。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalTextApi::class)
@Composable
internal fun MapsScreen(
    currentCoordinates: Coordinates?,
    headingDegrees: Float,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    var radiusMeters by remember { mutableFloatStateOf(1_000f) }
    // 地図の中心を現在地から動かした量（東・北、メートル）
    var panEast by remember { mutableFloatStateOf(0f) }
    var panNorth by remember { mutableFloatStateOf(0f) }
    var selectedShop by remember { mutableStateOf<ShopInfo?>(null) }

    val isPanned = abs(panEast) > 1f || abs(panNorth) > 1f

    // 方位センサーの更新で毎回作り直さないよう、位置とパン量をキーに覚えておく
    val baseLat = currentCoordinates?.lat
    val baseLon = currentCoordinates?.lon
    val center = remember(baseLat, baseLon, panEast, panNorth) {
        if (baseLat == null || baseLon == null) {
            null
        } else {
            MapProjection.fromOffset(Coordinates(baseLat, baseLon), panEast.toDouble(), panNorth.toDouble())
        }
    }

    // 表示範囲に入る店舗を近い順に拾う
    val visibleShops = remember(center, radiusMeters) {
        if (center == null) {
            emptyList()
        } else {
            ShopFinder.findNearestShops(center, MAX_RENDERED_SHOPS)
                .filter { it.distanceMeters <= radiusMeters * 1.15f }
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
                },
                actions = {
                    if (isPanned) {
                        IconButton(
                            onClick = {
                                panEast = 0f
                                panNorth = 0f
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MyLocation,
                                contentDescription = "現在地に戻す"
                            )
                        }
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
            if (center == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "現在地を取得しています",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "位置情報を許可すると、周辺の店舗を地図に表示します。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                return@Surface
            }

            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MAP_RADIUS_OPTIONS_METERS.forEach { option ->
                        FilterChip(
                            selected = radiusMeters == option,
                            onClick = {
                                radiusMeters = option
                                selectedShop = null
                            },
                            label = { Text(formatMapDistance(option)) }
                        )
                    }
                }

                Text(
                    text = buildString {
                        append("この範囲に ${visibleShops.size} 店舗")
                        if (visibleShops.size >= MAX_RENDERED_SHOPS) append("以上")
                        append(" ・ ドラッグで移動、タップで詳細")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    val widthPx = with(density) { maxWidth.toPx() }
                    val heightPx = with(density) { maxHeight.toPx() }
                    val metersPerPixel = radiusMeters / (min(widthPx, heightPx) / 2f)

                    // 画面座標に投影した店舗（タップ判定にも使う）
                    val projected = remember(visibleShops, center, widthPx, heightPx, metersPerPixel) {
                        visibleShops.map { shop ->
                            val (east, north) = MapProjection.offsetMeters(center, shop.coordinates)
                            Offset(
                                x = (widthPx / 2f + (east / metersPerPixel).toFloat()),
                                y = (heightPx / 2f - (north / metersPerPixel).toFloat())
                            ) to shop
                        }
                    }

                    // Canvas の描画ラムダは @Composable ではないため、テーマの値を先に取り出す
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val tertiaryColor = MaterialTheme.colorScheme.tertiary
                    val gridColor = MaterialTheme.colorScheme.outlineVariant
                    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
                    val labelStyle = MaterialTheme.typography.labelSmall

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(projected) {
                                detectTapGestures { tap ->
                                    val tolerance = 28.dp.toPx()
                                    selectedShop = projected
                                        .filter { (position, _) ->
                                            val dx = position.x - tap.x
                                            val dy = position.y - tap.y
                                            dx * dx + dy * dy <= tolerance * tolerance
                                        }
                                        .minByOrNull { (position, _) ->
                                            (position.x - tap.x) * (position.x - tap.x) +
                                                (position.y - tap.y) * (position.y - tap.y)
                                        }
                                        ?.second
                                }
                            }
                            .pointerInput(metersPerPixel) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    // 指の動きに地図が付いてくる（中心は逆方向へ動く）
                                    panEast -= dragAmount.x * metersPerPixel
                                    panNorth += dragAmount.y * metersPerPixel
                                    selectedShop = null
                                }
                            }
                    ) {
                        drawMapGrid(
                            radiusMeters = radiusMeters,
                            metersPerPixel = metersPerPixel,
                            headingDegrees = headingDegrees,
                            gridColor = gridColor,
                            centerColor = primaryColor,
                            textMeasurer = textMeasurer,
                            textStyle = labelStyle
                        )

                        val dotRadius = 4.dp.toPx()
                        val selectedName = selectedShop?.name

                        projected.forEach { (position, shop) ->
                            val isSelected = shop.name == selectedName
                            val isNearest = shop === visibleShops.firstOrNull()

                            if (isNearest || isSelected) {
                                drawCircle(
                                    color = primaryColor,
                                    radius = dotRadius * 2.6f,
                                    center = position,
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            }
                            drawCircle(
                                color = if (isSelected) tertiaryColor else primaryColor,
                                radius = if (isSelected) dotRadius * 1.8f else dotRadius,
                                center = position
                            )
                        }

                        // 近い 3 店舗は名前も描いて、どこに何があるか分かるようにする
                        projected.take(3).forEach { (position, shop) ->
                            drawText(
                                textMeasurer = textMeasurer,
                                text = shop.name,
                                topLeft = Offset(
                                    x = (position.x + dotRadius * 2.2f).coerceAtMost(size.width - 90.dp.toPx()),
                                    y = position.y - 6.dp.toPx()
                                ),
                                style = labelStyle.copy(color = onSurfaceColor),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                size = Size(88.dp.toPx(), 16.dp.toPx())
                            )
                        }
                    }
                }

                selectedShop?.let { shop ->
                    SelectedShopCard(
                        shop = shop,
                        onOpenMap = { openCoordinatesInMapApp(context, shop.coordinates, shop.name) },
                        onClose = { selectedShop = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedShopCard(
    shop: ShopInfo,
    onOpenMap: () -> Unit,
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
                text = "${formatMapDistance(shop.distanceMeters)} ・ ${bearingLabel(shop.bearingDegrees)}",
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
                FilledTonalButton(onClick = onClose) {
                    Text("閉じる")
                }
            }
        }
    }
}

/** 同心円・方位・現在地を描く。 */
@OptIn(ExperimentalTextApi::class)
private fun DrawScope.drawMapGrid(
    radiusMeters: Float,
    metersPerPixel: Float,
    headingDegrees: Float,
    gridColor: Color,
    centerColor: Color,
    textMeasurer: TextMeasurer,
    textStyle: TextStyle
) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val outerRadiusPx = radiusMeters / metersPerPixel

    // 十字の補助線（東西・南北）
    drawLine(
        color = gridColor,
        start = Offset(0f, center.y),
        end = Offset(size.width, center.y),
        strokeWidth = 1.dp.toPx()
    )
    drawLine(
        color = gridColor,
        start = Offset(center.x, 0f),
        end = Offset(center.x, size.height),
        strokeWidth = 1.dp.toPx()
    )

    // 同心円（1/3, 2/3, 1）
    listOf(1f / 3f, 2f / 3f, 1f).forEach { fraction ->
        drawCircle(
            color = gridColor,
            radius = outerRadiusPx * fraction,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        val label = formatMapDistance(radiusMeters * fraction)
        drawText(
            textMeasurer = textMeasurer,
            text = label,
            topLeft = Offset(center.x + 4.dp.toPx(), center.y - outerRadiusPx * fraction + 2.dp.toPx()),
            style = textStyle.copy(color = gridColor)
        )
    }

    // 方位（北を上に固定）
    val compassLabels = listOf("N" to 0f, "E" to 90f, "S" to 180f, "W" to 270f)
    compassLabels.forEach { (label, degrees) ->
        val rad = Math.toRadians(degrees.toDouble() - 90.0)
        val x = center.x + (cos(rad) * (outerRadiusPx + 14.dp.toPx())).toFloat()
        val y = center.y + (sin(rad) * (outerRadiusPx + 14.dp.toPx())).toFloat()
        drawText(
            textMeasurer = textMeasurer,
            text = label,
            topLeft = Offset(x - 6.dp.toPx(), y - 8.dp.toPx()),
            style = textStyle.copy(
                color = gridColor,
                fontWeight = FontWeight.Bold
            )
        )
    }

    // 端末の向き（方位センサー）を扇で示す
    drawArc(
        color = centerColor.copy(alpha = 0.18f),
        startAngle = -90f - headingDegrees - 30f,
        sweepAngle = 60f,
        useCenter = true,
        topLeft = Offset(center.x - outerRadiusPx, center.y - outerRadiusPx),
        size = Size(outerRadiusPx * 2f, outerRadiusPx * 2f)
    )

    // 現在地
    drawCircle(color = centerColor.copy(alpha = 0.25f), radius = 12.dp.toPx(), center = center)
    drawCircle(color = centerColor, radius = 5.dp.toPx(), center = center)
}

/** 距離の表示（1km 未満は m、それ以上は km）。 */
private fun formatMapDistance(meters: Float): String = if (meters < 1_000f) {
    "${meters.roundToInt()} m"
} else {
    val km = meters / 1_000f
    if (km >= 10f || km == km.roundToInt().toFloat()) {
        "${km.roundToInt()} km"
    } else {
        "${(km * 10).roundToInt() / 10f} km"
    }
}

/** 方角を 8 方位の日本語にする。 */
private fun bearingLabel(degrees: Double): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val index = (((degrees % 360) + 360) % 360 / 45.0).roundToInt() % 8
    return "${directions[index]}方向"
}

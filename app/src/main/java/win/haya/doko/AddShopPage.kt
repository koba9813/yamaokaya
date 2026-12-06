package win.haya.doko

import android.widget.Toast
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.MapView
import org.osmdroid.util.GeoPoint

private const val MAX_ADD_SHOP_NAME_LENGTH = 60
private const val MAX_ADD_SHOP_NOTE_LENGTH = 500

/** 追加画面で選べるカテゴリ。同梱データのカテゴリに「その他」を加えたもの。 */
private val ADD_SHOP_CATEGORIES = listOf(
    "醤油", "豚骨", "味噌", "塩", "家系", "二郎系", "煮干し",
    "つけ麺", "油そば", "鶏白湯", DEFAULT_SHOP_CATEGORY
)

/**
 * 同梱データに無い店舗を追加する画面。
 *
 * 追加した店舗はこの端末に保存し、近い店舗リスト・地図・ウィジェットにすぐ出る。
 * 「運営にも知らせる」を有効にすると、同じ内容を店舗追加の申請として送信する
 * （次回のデータ更新でアプリ全体に反映される）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddShopPage(
    initialCoordinates: Coordinates?,
    currentCoordinates: Coordinates?,
    localShops: List<LocalShop>,
    onAdd: (name: String, coordinates: Coordinates, category: String) -> Boolean,
    onRemoveLocalShop: (key: String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var shopName by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(DEFAULT_SHOP_CATEGORY) }
    var coordinates by remember { mutableStateOf(initialCoordinates ?: currentCoordinates) }
    var note by remember { mutableStateOf("") }
    var shareWithOperator by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val chain = ShopNames.chainIn(shopName)
    val needsBranch = chain != null && shopName.isNotBlank() && !ShopNames.hasBranch(shopName)
    val position = coordinates

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "店舗を追加",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "閉じる")
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "マップに出てこないラーメン店を登録します。登録した店舗はこの端末に保存され、" +
                        "近い店舗リストと地図にすぐ表示されます。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(16.dp))
                SectionTitle(title = "店舗")
                ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = shopName,
                            onValueChange = {
                                shopName = it.take(MAX_ADD_SHOP_NAME_LENGTH)
                                errorMessage = null
                            },
                            label = { Text("店舗名") },
                            placeholder = { Text("例: ラーメン 山岡家 ひたちなか店") },
                            isError = needsBranch,
                            supportingText = {
                                when {
                                    needsBranch -> Text(
                                        "$chain はチェーン店です。「$chain 〇〇店」のように支店名まで入れてください。"
                                    )

                                    else -> Text("チェーン店は「チェーン名 支店名」の形で入力してください。")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { categoryMenuOpen = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("カテゴリ: $category")
                        }
                        DropdownMenu(
                            expanded = categoryMenuOpen,
                            onDismissRequest = { categoryMenuOpen = false }
                        ) {
                            ADD_SHOP_CATEGORIES.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option) },
                                    onClick = {
                                        category = option
                                        categoryMenuOpen = false
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (position == null) {
                                "位置: 未設定"
                            } else {
                                "位置: %.5f, %.5f".format(position.lat, position.lon)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { coordinates = currentCoordinates },
                                enabled = currentCoordinates != null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("現在地")
                            }
                            OutlinedButton(
                                onClick = { pickerOpen = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Map,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("地図で選ぶ")
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it.take(MAX_ADD_SHOP_NOTE_LENGTH) },
                            label = { Text("メモ（任意）") },
                            placeholder = { Text("例: 2026年に開店。醤油と味噌があります") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "運営にも知らせる",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "次回のデータ更新で、ほかの端末にも表示されます（匿名で送信）。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = shareWithOperator,
                                onCheckedChange = { shareWithOperator = it }
                            )
                        }
                    }
                }

                errorMessage?.let { text ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        val target = coordinates
                        if (shopName.isBlank()) return@Button
                        if (needsBranch) {
                            errorMessage = "$chain はチェーン店です。「$chain 〇〇店」のように支店名まで入れてください。"
                            return@Button
                        }
                        if (target == null) {
                            errorMessage = "位置を決めてください（現在地か地図で選ぶ）。"
                            return@Button
                        }

                        val normalized = ShopNames.normalize(shopName)
                        val added = onAdd(normalized, target, category)
                        if (!added) {
                            errorMessage = "同じ店舗がすでに登録されています。"
                            return@Button
                        }

                        Toast.makeText(
                            context,
                            "「$normalized」を追加しました",
                            Toast.LENGTH_SHORT
                        ).show()

                        if (shareWithOperator) {
                            sending = true
                            scope.launch {
                                runCatching {
                                    FeedbackApi.submitShopReport(
                                        ShopReport(
                                            kind = ShopReportKind.NEW_SHOP,
                                            shopName = normalized,
                                            category = category,
                                            coordinates = target,
                                            comment = note.trim()
                                        ),
                                        getAppVersionName(context)
                                    )
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "端末には追加しましたが、運営への送信に失敗しました。",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                sending = false
                                onClose()
                            }
                        } else {
                            onClose()
                        }
                    },
                    enabled = !sending && shopName.isNotBlank() && coordinates != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (sending) "送信中..." else "この端末に追加")
                }

                if (localShops.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(24.dp))
                    SectionTitle(title = "この端末で追加した店舗")
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            localShops.forEachIndexed { index, shop ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = shop.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2
                                        )
                                        Text(
                                            text = "${shop.category} ・ %.5f, %.5f"
                                                .format(shop.coordinates.lat, shop.coordinates.lon),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onRemoveLocalShop(shop.key) }) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "${shop.name} を削除",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "追加した店舗はこの端末にだけ保存されます。" +
                        "アプリを削除すると消えるため、残したい店舗は「運営にも知らせる」で共有してください。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(28.dp))
            }
        }

        if (pickerOpen) {
            MapLocationPicker(
                initial = coordinates ?: currentCoordinates ?: DEFAULT_PICKER_CENTER,
                onConfirm = {
                    coordinates = it
                    pickerOpen = false
                },
                onDismiss = { pickerOpen = false }
            )
        }
    }
}

/** 地図の中央を店舗の位置として選ぶだけの画面。 */
@Composable
private fun MapLocationPicker(
    initial: Coordinates,
    onConfirm: (Coordinates) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var mapView by remember { mutableStateOf<MapView?>(null) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    configureOsmdroid(viewContext)
                    MapView(viewContext).apply {
                        setDestroyMode(false)
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        setUseDataConnection(true)
                        controller.setZoom(PICKER_ZOOM)
                        controller.setCenter(GeoPoint(initial.lat, initial.lon))
                        onResume()
                    }.also { mapView = it }
                }
            )

            // 画面中央の十字が選ぶ位置
            Image(
                painter = painterResource(id = R.drawable.ic_map_crosshair),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
            )

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shape = MaterialTheme.shapes.large,
                    tonalElevation = 3.dp,
                    shadowElevation = 3.dp
                ) {
                    Text(
                        text = "地図を動かして、店舗の位置を中央に合わせてください",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("キャンセル")
                }
                Button(
                    onClick = {
                        val center = mapView?.mapCenter
                        if (center != null) {
                            onConfirm(Coordinates(center.latitude, center.longitude))
                        } else {
                            onConfirm(initial)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("この場所にする")
                }
            }
        }
    }
}

private val DEFAULT_PICKER_CENTER = Coordinates(35.681236, 139.767125)

private const val PICKER_ZOOM = 17.0

package win.haya.doko

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView

private const val MAX_ADD_SHOP_NAME_LENGTH = 60
private const val MAX_ADD_SHOP_NOTE_LENGTH = 500

/** 追加申請で選べるカテゴリ。同梱データのカテゴリに「その他」を加えたもの。 */
private val ADD_SHOP_CATEGORIES = listOf(
    "醤油", "豚骨", "味噌", "塩", "家系", "二郎系", "煮干し",
    "つけ麺", "油そば", "鶏白湯", DEFAULT_SHOP_CATEGORY
)

/**
 * マップにない店舗を開発者へ申請する画面。
 *
 * この端末だけに店舗を足すのではなく、 [ShopReportKind.NEW_SHOP] の申請として送る。
 * 開発者が内容を確認してから同梱データに反映するため、反映は次回のデータ更新になる。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddShopPage(
    initialCoordinates: Coordinates?,
    currentCoordinates: Coordinates?,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var shopName by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(DEFAULT_SHOP_CATEGORY) }
    var coordinates by remember { mutableStateOf(initialCoordinates ?: currentCoordinates) }
    var sourceUrl by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val chain = ShopNames.chainIn(shopName)
    val needsBranch = chain != null && shopName.isNotBlank() && !ShopNames.hasBranch(shopName)
    // リンクは任意。ただし貼るなら URL の形になっているかだけ見る。
    val sourceInvalid = sourceUrl.isNotBlank() && !sourceUrl.trim().startsWith("http")

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "店舗の追加を申請",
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
                    text = "マップに出てこないラーメン店を、アプリのデータに追加する申請です。" +
                        "開発者が確認してから反映するため、すぐには表示されません。",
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
                            text = if (coordinates == null) {
                                "位置: 未設定"
                            } else {
                                "位置: %.5f, %.5f".format(
                                    coordinates?.lat ?: 0.0,
                                    coordinates?.lon ?: 0.0
                                )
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
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                SectionTitle(title = "確認できる情報")
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = sourceUrl,
                            onValueChange = {
                                sourceUrl = it.take(MAX_ADD_SHOP_NOTE_LENGTH)
                                errorMessage = null
                            },
                            label = { Text("出典リンク（任意）") },
                            placeholder = { Text("https://maps.app.goo.gl/... など") },
                            singleLine = true,
                            isError = sourceInvalid,
                            supportingText = {
                                if (sourceInvalid) {
                                    Text("http から始まる URL を貼ってください。")
                                } else {
                                    Text(
                                        "このお店が実在すると分かるページの URL を貼ってください" +
                                            "（Google マップの共有リンク・お店の公式サイト・食べログなど）。" +
                                            "任意ですが、あると確認が早くなります。"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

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
                        if (sourceInvalid) {
                            errorMessage = "出典リンクは http から始まる URL を貼ってください。"
                            return@Button
                        }

                        val normalized = ShopNames.normalize(shopName)
                        val comment = buildList {
                            val url = sourceUrl.trim()
                            if (url.isNotEmpty()) add("出典: $url")
                            val memo = note.trim()
                            if (memo.isNotEmpty()) add(memo)
                        }.joinToString("\n")

                        sending = true
                        scope.launch {
                            val sent = runCatching {
                                FeedbackApi.submitShopReport(
                                    ShopReport(
                                        kind = ShopReportKind.NEW_SHOP,
                                        shopName = normalized,
                                        category = category,
                                        coordinates = target,
                                        comment = comment
                                    ),
                                    getAppVersionName(context)
                                )
                            }.isSuccess
                            sending = false
                            Toast.makeText(
                                context,
                                if (sent) {
                                    "「$normalized」の追加を申請しました"
                                } else {
                                    "送信に失敗しました。通信環境を確認して、もう一度お試しください。"
                                },
                                Toast.LENGTH_LONG
                            ).show()
                            if (sent) onClose()
                        }
                    },
                    enabled = !sending && shopName.isNotBlank() && coordinates != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (sending) "送信中..." else "この内容で申請する")
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "送るのは店舗名・カテゴリ・位置・メモだけで、端末を特定する情報は含みません。" +
                        "反映されると、ほかの端末のアプリにも表示されます。",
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
                        // osmdroid 標準の拡大・縮小ボタンは画面下に重なって見づらいので消す
                        setBuiltInZoomControls(false)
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
                    .statusBarsPadding()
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

            // 下部の操作は、地図に埋もれないよう 1 枚のカードにまとめる
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = CircleShape,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline
                        )
                    ) {
                        Text("キャンセル", fontWeight = FontWeight.Bold)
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
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("この場所にする", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private val DEFAULT_PICKER_CENTER = Coordinates(35.681236, 139.767125)

private const val PICKER_ZOOM = 17.0

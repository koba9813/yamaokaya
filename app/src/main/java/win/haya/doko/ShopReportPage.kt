package win.haya.doko

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val MAX_SHOP_NAME_LENGTH = 60
private const val MAX_COMMENT_LENGTH = 1000

/** カテゴリの選択肢。同梱データのカテゴリに「その他」を加えたもの。 */
private val REPORT_CATEGORIES = listOf(
    "醤油", "豚骨", "味噌", "塩", "家系", "二郎系", "煮干し",
    "つけ麺", "油そば", "鶏白湯", DEFAULT_SHOP_CATEGORY
)

/**
 * 店舗情報の修正申請画面。
 *
 * メッセージ機能とは別の経路で、店舗単位の申請を送る。
 * [target] に店舗を渡すと、その店舗の情報を初期値として入力欄に載せる。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShopReportPage(
    target: ShopInfo?,
    currentCoordinates: Coordinates?,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appVersion = remember { getAppVersionName(context) }

    var kind by remember { mutableStateOf(if (target == null) ShopReportKind.NEW_SHOP else ShopReportKind.WRONG_INFO) }
    var shopName by remember { mutableStateOf(target?.name.orEmpty()) }
    var category by remember { mutableStateOf(target?.category ?: DEFAULT_SHOP_CATEGORY) }
    var coordinates by remember { mutableStateOf(target?.coordinates ?: currentCoordinates) }
    var comment by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    var categoryMenuOpen by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "店舗情報の修正申請",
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
            Spacer(modifier = Modifier.height(12.dp))

            if (sent) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "申請を送信しました",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "内容を確認して、次のデータ更新に反映します。貴重な情報ありがとうございます。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text("閉じる")
                }
                Spacer(modifier = Modifier.height(28.dp))
                return@Column
            }

            SectionTitle(title = "申請の種類")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShopReportKind.entries.forEach { entry ->
                    FilterChip(
                        selected = entry == kind,
                        onClick = {
                            kind = entry
                            errorMessage = null
                        },
                        label = { Text(entry.label, style = MaterialTheme.typography.labelLarge) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = kind.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))
            SectionTitle(title = "店舗")
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = shopName,
                        onValueChange = { shopName = it.take(MAX_SHOP_NAME_LENGTH) },
                        label = { Text("店舗名") },
                        placeholder = { Text("例: ラーメン 山岡家 水戸店") },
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
                        REPORT_CATEGORIES.forEach { option ->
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
                    val position = coordinates
                    Text(
                        text = if (position == null) {
                            "座標: 未設定"
                        } else {
                            "座標: %.5f, %.5f".format(position.lat, position.lon)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { coordinates = currentCoordinates },
                            enabled = currentCoordinates != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("現在地を使う")
                        }
                        OutlinedButton(
                            onClick = {
                                val base = target?.coordinates ?: currentCoordinates
                                coordinates = base
                            },
                            enabled = target != null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("元に戻す")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it.take(MAX_COMMENT_LENGTH) },
                        label = { Text("コメント（任意）") },
                        placeholder = { Text("例: 2026年に開店。醤油と味噌があります") },
                        minLines = 4,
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
                    scope.launch {
                        busy = true
                        errorMessage = null
                        val needsCoordinates = kind == ShopReportKind.NEW_SHOP
                        if (needsCoordinates && coordinates == null) {
                            errorMessage = "マップにない店舗の申請には座標が必要です。現在地で登録してください。"
                            busy = false
                            return@launch
                        }
                        try {
                            FeedbackApi.submitShopReport(
                                ShopReport(
                                    kind = kind,
                                    shopName = shopName.trim(),
                                    category = category,
                                    coordinates = coordinates,
                                    comment = comment.trim()
                                ),
                                appVersion
                            )
                            sent = true
                        } catch (error: FeedbackException) {
                            errorMessage = error.message
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && shopName.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text("申請を送る")
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "店舗名・座標・カテゴリ・コメントだけを送信します。位置情報は申請の座標としてのみ使われ、" +
                    "それ以外の用途には使いません。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

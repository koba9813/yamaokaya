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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val MAX_MESSAGE_LENGTH = 2000

/**
 * 開発者とのメッセージ画面。
 *
 * 1 通目を送ると匿名のスレッドができ、以後はそのスレッド内でやり取りする。
 * 送信したスレッドとトークンは端末内にだけ保存する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedbackPage(onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { FeedbackStore(context) }
    var threads by remember { mutableStateOf(store.threads()) }
    var selectedThread by remember { mutableStateOf<StoredThread?>(null) }

    fun refreshThreads() {
        threads = store.threads()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedThread != null) "やり取り" else "開発者にメッセージ",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (selectedThread != null) {
                                selectedThread = null
                                refreshThreads()
                            } else {
                                onClose()
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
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

            val thread = selectedThread
            if (thread == null) {
                NewMessageForm(
                    onCreated = { created ->
                        store.add(created)
                        refreshThreads()
                        selectedThread = created
                    }
                )

                Spacer(modifier = Modifier.height(20.dp))
                SectionTitle(title = "送信履歴")
                if (threads.isEmpty()) {
                    Text(
                        text = "まだ送信したメッセージはありません。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                } else {
                    threads.forEach { stored ->
                        ThreadRow(thread = stored, onClick = { selectedThread = stored })
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "アカウント登録はありません。スレッドごとの合言葉（トークン）を端末に保存し、" +
                        "それだけで自分のやり取りを読み書きします。アプリを削除すると、過去のやり取りは" +
                        "端末から読めなくなります。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            } else {
                ThreadDetail(thread = thread, onChanged = { refreshThreads() })
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

@Composable
private fun FeedbackBanner(text: String, isError: Boolean) {
    val container = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val content = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(color = container, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = content,
            modifier = Modifier.padding(14.dp)
        )
    }
}

@Composable
private fun NewMessageForm(onCreated: (StoredThread) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appVersion = remember { getAppVersionName(context) }
    var category by remember { mutableStateOf(FeedbackCategory.BUG) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    SectionTitle(title = "新しく送る")
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FeedbackCategory.entries.forEach { entry ->
                    FilterChip(
                        selected = entry == category,
                        onClick = { category = entry },
                        label = { Text(entry.label, style = MaterialTheme.typography.labelLarge) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = category.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = message,
                onValueChange = { message = it.take(MAX_MESSAGE_LENGTH) },
                label = { Text("メッセージ") },
                placeholder = { Text("例: マップを開くと落ちます（Android 16 / V.beta4.0）") },
                minLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${message.length} / $MAX_MESSAGE_LENGTH",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )

            errorMessage?.let { text ->
                Spacer(modifier = Modifier.height(8.dp))
                FeedbackBanner(text = text, isError = true)
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        errorMessage = null
                        try {
                            val created = FeedbackApi.createThread(category, message.trim(), appVersion)
                            message = ""
                            onCreated(created)
                        } catch (error: FeedbackException) {
                            errorMessage = error.message
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && message.isNotBlank(),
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
                Text("送信する")
            }
        }
    }
}

@Composable
private fun ThreadRow(thread: StoredThread, onClick: () -> Unit) {
    val category = feedbackCategoryOf(thread.category)
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${category.label}（${thread.createdAt.take(10)}）",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "タップでやり取りを開く",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThreadDetail(thread: StoredThread, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { FeedbackStore(context) }
    var messages by remember(thread.id) { mutableStateOf<List<FeedbackMessage>?>(null) }
    var closed by remember(thread.id) { mutableStateOf(false) }
    var reply by remember(thread.id) { mutableStateOf("") }
    var busy by remember(thread.id) { mutableStateOf(false) }
    var errorMessage by remember(thread.id) { mutableStateOf<String?>(null) }

    suspend fun load() {
        busy = true
        try {
            val fetched = FeedbackApi.fetchThread(thread)
            messages = fetched.messages
            closed = fetched.closed
            store.updateLastReadCount(thread.id, fetched.messages.size)
            onChanged()
            errorMessage = null
        } catch (error: FeedbackException) {
            errorMessage = error.message
        } finally {
            busy = false
        }
    }

    LaunchedEffect(thread.id) { load() }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = feedbackCategoryOf(thread.category).label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(8.dp))
        TextButton(onClick = { scope.launch { load() } }, enabled = !busy) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("更新")
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
    }

    errorMessage?.let { text ->
        FeedbackBanner(text = text, isError = true)
        Spacer(modifier = Modifier.height(8.dp))
    }

    val current = messages
    if (current == null) {
        Text(
            text = "読み込み中...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        current.forEach { message -> MessageBubble(message) }
        if (closed) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "このスレッドは開発者がクローズしました。追記すると再び開きます。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Spacer(modifier = Modifier.height(16.dp))
    OutlinedTextField(
        value = reply,
        onValueChange = { reply = it.take(MAX_MESSAGE_LENGTH) },
        label = { Text("追記する") },
        minLines = 3,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(8.dp))
    Button(
        onClick = {
            val body = reply.trim()
            reply = ""
            scope.launch {
                busy = true
                try {
                    FeedbackApi.sendMessage(thread, body)
                    load()
                } catch (error: FeedbackException) {
                    errorMessage = error.message
                    busy = false
                }
            }
        },
        enabled = !busy && reply.isNotBlank(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("追記を送る")
    }
}

@Composable
private fun MessageBubble(message: FeedbackMessage) {
    val isDeveloper = message.isDeveloper
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = MaterialTheme.shapes.large
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isDeveloper) "開発者" else "あなた",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isDeveloper) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message.createdAt.replace("T", " ").take(16),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = message.body, style = MaterialTheme.typography.bodyMedium)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

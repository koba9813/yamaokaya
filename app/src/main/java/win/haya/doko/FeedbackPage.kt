package win.haya.doko

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private const val MAX_MESSAGE_LENGTH = 2000

/**
 * 開発者とのメッセージ画面。
 *
 * メッセンジャーアプリと同じように「受信箱 → トーク」の 2 段構成にする。
 * 1 通目を送ると匿名のスレッドができ、以後はそのスレッド内でやり取りする。
 * スレッドとトークンは端末内にだけ保存する。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedbackPage(onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { FeedbackStore(context) }

    var threads by remember { mutableStateOf(store.threads()) }
    var selected by remember { mutableStateOf<StoredThread?>(null) }
    var composing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    // 一覧のプレビュー・未読表示のために、各スレッドの最後の状態を取っておく
    val previews = remember { mutableStateMapOf<String, FeedbackThread>() }
    var loadingPreviews by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf(false) }

    fun refreshThreads() {
        threads = store.threads()
    }

    LaunchedEffect(threads.map { it.id }, refreshTick) {
        if (threads.isEmpty()) {
            loadingPreviews = false
            return@LaunchedEffect
        }
        loadingPreviews = true
        var failed = false
        val fetched = supervisorScope {
            threads.map { thread ->
                async {
                    runCatching { FeedbackApi.fetchThread(thread) }
                        .onFailure { failed = true }
                        .getOrNull()
                        ?.let { thread.id to it }
                }
            }.awaitAll().filterNotNull()
        }
        fetched.forEach { (id, thread) -> previews[id] = thread }
        previewError = failed
        loadingPreviews = false
    }

    BackHandler(enabled = selected != null || composing) {
        if (selected != null) {
            selected = null
            refreshThreads()
        } else {
            composing = false
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            when {
                selected != null -> ChatTopBar(
                    thread = selected!!,
                    onBack = {
                        selected = null
                        refreshTick++
                    },
                    onRefresh = { refreshTick++ }
                )

                composing -> TopAppBar(
                    title = {
                        Text(
                            text = "新しく送る",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { composing = false }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                        }
                    }
                )

                else -> TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "開発者にメッセージ",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "不具合やアイデアを直接やり取りできます",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (selected == null && !composing && threads.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { composing = true },
                    icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    text = { Text("新しく送る") }
                )
            }
        }
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        val thread = selected
        when {
            thread != null -> ChatScreen(
                thread = thread,
                refreshTick = refreshTick,
                onLoaded = { fetched -> previews[thread.id] = fetched },
                modifier = modifier
            )

            composing -> ComposeMessageScreen(
                onSent = { created ->
                    store.add(created)
                    refreshThreads()
                    previews[created.id] = FeedbackThread(
                        id = created.id,
                        category = created.category,
                        closed = false,
                        messages = emptyList()
                    )
                    composing = false
                    selected = created
                },
                modifier = modifier
            )

            else -> InboxScreen(
                threads = threads,
                previews = previews,
                loading = loadingPreviews,
                loadFailed = previewError,
                onOpen = { stored -> selected = stored },
                onCompose = { composing = true },
                onRetry = { refreshTick++ },
                modifier = modifier
            )
        }
    }
}

/** トーク画面のヘッダー（相手のアイコン・名前・状態）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    thread: StoredThread,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val category = feedbackCategoryOf(thread.category)
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
            }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryAvatar(category = category, size = 36.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "開発者とのやり取り",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = "更新")
            }
        }
    )
}

/** 受信箱（スレッド一覧）。 */
@Composable
private fun InboxScreen(
    threads: List<StoredThread>,
    previews: Map<String, FeedbackThread>,
    loading: Boolean,
    loadFailed: Boolean,
    onOpen: (StoredThread) -> Unit,
    onCompose: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (threads.isEmpty()) {
        EmptyInbox(onCompose = onCompose, modifier = modifier)
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (loading) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "やり取りを読み込み中...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (loadFailed) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "一部のやり取りを読み込めませんでした",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetry) { Text("再試行") }
                    }
                }
            }
        }

        items(threads, key = { it.id }) { stored ->
            ConversationRow(
                stored = stored,
                thread = previews[stored.id],
                onClick = { onOpen(stored) }
            )
        }

        item {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "アカウント登録はありません。やり取りごとの合言葉（トークン）を端末に保存し、" +
                    "それだけで自分のやり取りを読み書きします。アプリを削除すると、過去のやり取りは" +
                    "端末から読めなくなります。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}

/** 一覧の 1 行（アイコン・種類・プレビュー・時刻・未読）。 */
@Composable
private fun ConversationRow(
    stored: StoredThread,
    thread: FeedbackThread?,
    onClick: () -> Unit
) {
    val category = feedbackCategoryOf(stored.category)
    val last = thread?.messages?.lastOrNull()
    val unread = last != null && last.isDeveloper && thread.messages.size > stored.lastReadCount
    val preview = when {
        last == null -> "タップしてやり取りを開く"
        last.isDeveloper -> "開発者: ${last.body.oneLine()}"
        else -> last.body.oneLine()
    }
    val timestamp = last?.createdAt ?: stored.createdAt

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CategoryAvatar(category = category, size = 52.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (thread?.closed == true) {
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusTag(text = "終了")
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium,
                color = if (unread) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = timestampLabel(timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (unread) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            } else {
                Spacer(modifier = Modifier.size(10.dp))
            }
        }
    }
}

/** スレッドが 1 つも無いときの案内。 */
@Composable
private fun EmptyInbox(onCompose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CategoryAvatar(category = FeedbackCategory.OTHER, size = 72.dp)
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "まだやり取りがありません",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "気づいた不具合や「こうなったらいいな」を、開発者に直接送れます。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onCompose) {
            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("メッセージを書く")
        }
    }
}

/** 1 通目の作成画面。 */
@Composable
private fun ComposeMessageScreen(
    onSent: (StoredThread) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appVersion = remember { getAppVersionName(context) }
    val focusRequester = remember { FocusRequester() }

    var category by remember { mutableStateOf(FeedbackCategory.BUG) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp)
    ) {
        Text(
            text = "種類",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FeedbackCategory.entries.forEach { entry ->
                FilterChip(
                    selected = entry == category,
                    onClick = { category = entry },
                    label = { Text(entry.label) },
                    leadingIcon = {
                        Icon(
                            imageVector = categoryIcon(entry),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = category.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = message,
            onValueChange = { message = it.take(MAX_MESSAGE_LENGTH) },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .focusRequester(focusRequester),
            placeholder = { Text("例: マップを開くと落ちます（Android 16 / V.beta4.0）") },
            shape = RoundedCornerShape(20.dp)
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
                        onSent(created)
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
        Spacer(modifier = Modifier.navigationBarsPadding())
        Spacer(modifier = Modifier.height(12.dp))
    }
}

/** トーク画面（吹き出しの一覧 + 入力欄）。 */
@Composable
private fun ChatScreen(
    thread: StoredThread,
    refreshTick: Int,
    onLoaded: (FeedbackThread) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val store = remember { FeedbackStore(context) }
    val scope = rememberCoroutineScope()

    var data by remember(thread.id) { mutableStateOf<FeedbackThread?>(null) }
    var loading by remember(thread.id) { mutableStateOf(true) }
    var sending by remember(thread.id) { mutableStateOf(false) }
    var errorMessage by remember(thread.id) { mutableStateOf<String?>(null) }
    var reply by remember(thread.id) { mutableStateOf("") }
    var scrollToBottom by remember(thread.id) { mutableStateOf(0) }

    val listState = rememberLazyListState()
    val rows = remember(data) { chatRows(data?.messages.orEmpty()) }

    suspend fun load() {
        loading = true
        try {
            val fetched = FeedbackApi.fetchThread(thread)
            data = fetched
            store.updateLastReadCount(thread.id, fetched.messages.size)
            onLoaded(fetched)
            errorMessage = null
            scrollToBottom++
        } catch (error: FeedbackException) {
            errorMessage = error.message
        } finally {
            loading = false
        }
    }

    LaunchedEffect(thread.id, refreshTick) { load() }

    // 新しいメッセージが来たら一番下まで送る
    LaunchedEffect(scrollToBottom, rows.size) {
        if (rows.isNotEmpty()) listState.animateScrollToItem(rows.lastIndex)
    }

    Column(modifier = modifier) {
        Box(modifier = Modifier.weight(1f)) {
            if (data == null && loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    rows.forEachIndexed { index, row ->
                        item(key = index) {
                            when (row) {
                                is ChatRow.Day -> DaySeparator(row.label)
                                is ChatRow.Message -> MessageBubble(row.message)
                            }
                        }
                    }
                    if (data?.closed == true) {
                        item { SystemNotice("開発者がこのやり取りを終了しました。返信すると再開します。") }
                    }
                }
            }
        }

        errorMessage?.let { text ->
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                FeedbackBanner(text = text, isError = true)
            }
        }

        ComposerBar(
            value = reply,
            onValueChange = { reply = it.take(MAX_MESSAGE_LENGTH) },
            sending = sending,
            onSend = {
                val body = reply.trim()
                if (body.isNotEmpty()) {
                    reply = ""
                    scope.launch {
                        sending = true
                        try {
                            FeedbackApi.sendMessage(thread, body)
                            load()
                        } catch (error: FeedbackException) {
                            reply = body
                            errorMessage = error.message
                        } finally {
                            sending = false
                        }
                    }
                }
            }
        )
    }
}

/** 吹き出しの 1 行分。 */
private sealed interface ChatRow {
    data class Day(val label: String) : ChatRow
    data class Message(val message: FeedbackMessage) : ChatRow
}

private fun chatRows(messages: List<FeedbackMessage>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var lastDay = ""
    messages.forEach { message ->
        val day = message.createdAt.take(10)
        if (day.isNotBlank() && day != lastDay) {
            rows += ChatRow.Day(formatDay(day))
            lastDay = day
        }
        rows += ChatRow.Message(message)
    }
    return rows
}

/** 日付の区切り。 */
@Composable
private fun DaySeparator(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

/** 中央に出すシステムのお知らせ（クローズなど）。 */
@Composable
private fun SystemNotice(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
    }
}

/** 1 通分の吹き出し。ユーザーは右、開発者は左に寄せる。 */
@Composable
private fun MessageBubble(message: FeedbackMessage) {
    val isDeveloper = message.isDeveloper
    val bubbleColor = if (isDeveloper) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.primary
    }
    val textColor = if (isDeveloper) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = if (isDeveloper) Arrangement.Start else Arrangement.End
    ) {
        if (isDeveloper) {
            CategoryAvatar(category = FeedbackCategory.OTHER, size = 32.dp, developer = true)
            Spacer(modifier = Modifier.width(6.dp))
        }

        Column(horizontalAlignment = if (isDeveloper) Alignment.Start else Alignment.End) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = if (isDeveloper) 4.dp else 18.dp,
                    bottomEnd = if (isDeveloper) 18.dp else 4.dp
                ),
                color = bubbleColor,
                modifier = Modifier.widthIn(max = 280.dp)
            ) {
                Text(
                    text = message.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            Text(
                text = clockOf(message.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

/** 下端の入力欄。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerBar(
    value: String,
    onValueChange: (String) -> Unit,
    sending: Boolean,
    onSend: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("メッセージを入力") },
                maxLines = 5,
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledIconButton(
                onClick = onSend,
                enabled = !sending && value.isNotBlank(),
                modifier = Modifier.size(48.dp)
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "送信"
                    )
                }
            }
        }
    }
}

/** 種類を表す丸いアイコン。 */
@Composable
private fun CategoryAvatar(
    category: FeedbackCategory,
    size: Dp,
    developer: Boolean = false
) {
    val container = if (developer) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        when (category) {
            FeedbackCategory.BUG -> MaterialTheme.colorScheme.errorContainer
            FeedbackCategory.IDEA -> MaterialTheme.colorScheme.tertiaryContainer
            FeedbackCategory.OTHER -> MaterialTheme.colorScheme.secondaryContainer
        }
    }
    val content = if (developer) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        when (category) {
            FeedbackCategory.BUG -> MaterialTheme.colorScheme.onErrorContainer
            FeedbackCategory.IDEA -> MaterialTheme.colorScheme.onTertiaryContainer
            FeedbackCategory.OTHER -> MaterialTheme.colorScheme.onSecondaryContainer
        }
    }

    Surface(shape = CircleShape, color = container, modifier = Modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = categoryIcon(category),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(size * 0.5f)
            )
        }
    }
}

/** 小さなラベル（終了 など）。 */
@Composable
private fun StatusTag(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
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

private fun categoryIcon(category: FeedbackCategory): ImageVector = when (category) {
    FeedbackCategory.BUG -> Icons.Filled.BugReport
    FeedbackCategory.IDEA -> Icons.Filled.Lightbulb
    FeedbackCategory.OTHER -> Icons.Filled.Chat
}

private fun String.oneLine(): String =
    replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').replace(Regex(" +"), " ").trim()

// --- 日時の表示 ---------------------------------------------------------

private val isoParser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
    timeZone = TimeZone.getTimeZone("UTC")
}
private val clockFormat = SimpleDateFormat("H:mm", Locale.JAPAN)
private val monthDayFormat = SimpleDateFormat("M/d", Locale.JAPAN)
private val dayParser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val dayFormat = SimpleDateFormat("M月d日(E)", Locale.JAPAN)

private fun parseIso(value: String) = try {
    isoParser.parse(value.take(19))
} catch (error: Exception) {
    null
}

/** 吹き出しの時刻（端末のタイムゾーン）。 */
private fun clockOf(value: String): String {
    val date = parseIso(value) ?: return ""
    return clockFormat.format(date)
}

/** 一覧の時刻。今日なら時刻、それ以外は日付。 */
private fun timestampLabel(value: String): String {
    val date = parseIso(value) ?: return ""
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { time = date }
    val sameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) clockFormat.format(date) else monthDayFormat.format(date)
}

/** 日付の区切り（yyyy-MM-dd）。 */
private fun formatDay(day: String): String {
    val date = try {
        dayParser.parse(day)
    } catch (error: Exception) {
        null
    }
    return if (date == null) day else dayFormat.format(date)
}

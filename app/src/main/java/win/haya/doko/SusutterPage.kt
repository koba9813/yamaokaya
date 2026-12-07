package win.haya.doko

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.GetCredentialRequest
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private const val MAX_CAPTION_LENGTH = 300

/**
 * Susutter — ラーメンの写真を送り合う付属 SNS。
 *
 * パスキーでログインし、写真を店舗に紐づけて投稿する。フィードはログインした人だけが見られる。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SusutterPage(
    currentCoordinates: Coordinates?,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val session = remember { SusutterSession(context) }
    val scope = rememberCoroutineScope()

    var user by remember { mutableStateOf(session.user()) }
    var token by remember { mutableStateOf(session.token()) }
    var composing by remember { mutableStateOf(false) }
    var feed by remember { mutableStateOf<List<SusutterPost>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var authBusy by remember { mutableStateOf(false) }

    // 画像は Bearer 付きで取りに行く
    val imageLoader = remember(token) {
        val baseHost = SusutterApi.baseHost
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val current = token
                val request = chain.request()
                // トークンは Susutter のサーバーにだけ付ける（別ホストの画像 URL に漏らさない）
                val authorized = if (current.isNullOrBlank() ||
                    !request.url.host.equals(baseHost, ignoreCase = true)
                ) {
                    request
                } else {
                    request.newBuilder()
                        .header("Authorization", "Bearer $current")
                        .build()
                }
                chain.proceed(authorized)
            }
            .build()
        ImageLoader.Builder(context)
            .okHttpClient(client)
            .crossfade(true)
            .build()
    }

    suspend fun loadFeed() {
        val current = token ?: return
        loading = true
        try {
            val page = SusutterApi.feed(current)
            feed = page.posts
            errorMessage = null
        } catch (error: SusutterException) {
            if (error.message?.contains("ログイン") == true) {
                session.clear()
                token = null
                user = null
            }
            errorMessage = error.message
        } finally {
            loading = false
        }
    }

    LaunchedEffect(token) {
        if (token != null) loadFeed()
    }

    fun handleAuth(result: SusutterCredentials) {
        session.save(result)
        token = result.token
        user = result.user
        errorMessage = null
    }

    val credentialManager = remember { CredentialManager.create(context) }

    fun register() {
        scope.launch {
            authBusy = true
            errorMessage = null
            try {
                val (sessionId, optionsJson) = SusutterApi.registerOptions("")
                val response = credentialManager.createCredential(
                    context = context,
                    request = CreatePublicKeyCredentialRequest(optionsJson)
                )
                val credential = response as? androidx.credentials.CreatePublicKeyCredentialResponse
                    ?: throw SusutterException("パスキーを作成できませんでした")
                handleAuth(SusutterApi.registerVerify(sessionId, credential.registrationResponseJson))
                loadFeed()
            } catch (error: CreateCredentialCancellationException) {
                errorMessage = "パスキーの作成をキャンセルしました"
            } catch (error: SusutterException) {
                errorMessage = error.message
            } catch (error: Exception) {
                errorMessage = "パスキーを作成できませんでした（${error.javaClass.simpleName}）"
            } finally {
                authBusy = false
            }
        }
    }

    fun login() {
        scope.launch {
            authBusy = true
            errorMessage = null
            try {
                val (sessionId, optionsJson) = SusutterApi.loginOptions()
                val request = GetCredentialRequest(
                    listOf(GetPublicKeyCredentialOption(optionsJson))
                )
                val result = credentialManager.getCredential(context = context, request = request)
                val credential = result.credential as? PublicKeyCredential
                    ?: throw SusutterException("パスキーでログインできませんでした")
                handleAuth(SusutterApi.loginVerify(sessionId, credential.authenticationResponseJson))
                loadFeed()
            } catch (error: GetCredentialCancellationException) {
                errorMessage = "ログインをキャンセルしました"
            } catch (error: SusutterException) {
                errorMessage = error.message
            } catch (error: Exception) {
                errorMessage = "パスキーでログインできませんでした（${error.javaClass.simpleName}）"
            } finally {
                authBusy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (composing) composing = false else onClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (composing) "投稿する" else "Susutter",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (composing) {
                                "写真と店舗を選んで投稿"
                            } else {
                                user?.displayName?.let { "$it ・ ラーメン写真のSNS" } ?: "ラーメン写真のSNS"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (token != null && !composing) {
                        IconButton(onClick = { scope.launch { loadFeed() } }, enabled = !loading) {
                            Icon(Icons.Filled.Refresh, contentDescription = "更新")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when {
            token == null -> SusutterAuth(
                busy = authBusy,
                errorMessage = errorMessage,
                onRegister = ::register,
                onLogin = ::login,
                modifier = modifier
            )

            composing -> SusutterCompose(
                currentCoordinates = currentCoordinates,
                onCancel = { composing = false },
                onSubmit = { shop, category, lat, lon, caption, bytes ->
                    val current = token
                    if (current != null) {
                        scope.launch {
                            authBusy = true
                            errorMessage = null
                            try {
                                val postId = SusutterApi.createPost(
                                    current, shop, category, lat, lon, caption
                                )
                                SusutterApi.uploadImage(current, postId, bytes)
                                composing = false
                                loadFeed()
                            } catch (error: SusutterException) {
                                errorMessage = error.message
                            } finally {
                                authBusy = false
                            }
                        }
                    }
                },
                busy = authBusy,
                errorMessage = errorMessage,
                modifier = modifier
            )

            else -> SusutterFeedScreen(
                posts = feed,
                loading = loading,
                errorMessage = errorMessage,
                imageLoader = imageLoader,
                onRefresh = { scope.launch { loadFeed() } },
                onCompose = { composing = true },
                onToggleLike = { post ->
                    scope.launch {
                        val current = token ?: return@launch
                        val target = !post.liked
                        feed = feed.map {
                            if (it.id == post.id) {
                                it.copy(liked = target, likes = it.likes + if (target) 1 else -1)
                            } else {
                                it
                            }
                        }
                        runCatching { SusutterApi.setLike(current, post.id, target) }
                            .onSuccess { count ->
                                feed = feed.map {
                                    if (it.id == post.id) it.copy(likes = count) else it
                                }
                            }
                            .onFailure { errorMessage = it.message }
                    }
                },
                onDelete = { post ->
                    scope.launch {
                        val current = token ?: return@launch
                        runCatching { SusutterApi.deletePost(current, post.id) }
                            .onSuccess { feed = feed.filterNot { it.id == post.id } }
                            .onFailure { errorMessage = it.message }
                    }
                },
                onLogout = {
                    val current = token
                    scope.launch {
                        if (current != null) SusutterApi.logout(current)
                        session.clear()
                        token = null
                        user = null
                        feed = emptyList()
                    }
                },
                modifier = modifier
            )
        }
    }
}

/** 未ログイン時の案内。 */
@Composable
private fun SusutterAuth(
    busy: Boolean,
    errorMessage: String?,
    onRegister: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
            Box(modifier = Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Susutter",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "食べたラーメンの写真を、店舗に紐づけて送り合えます。" +
                "投稿も閲覧も、Ramen is Doko? を入れている人だけのクローズドな SNS です。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = onRegister,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text("パスキーで登録する")
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onLogin,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("パスキーでログイン")
        }

        errorMessage?.let { text ->
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "パスワードもメールアドレスも使いません。指紋・顔・画面ロックで本人確認し、" +
                "端末の Keystore に保存されたパスキーだけでログインします。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** フィード。 */
@Composable
private fun SusutterFeedScreen(
    posts: List<SusutterPost>,
    loading: Boolean,
    errorMessage: String?,
    imageLoader: ImageLoader,
    onRefresh: () -> Unit,
    onCompose: () -> Unit,
    onToggleLike: (SusutterPost) -> Unit,
    onDelete: (SusutterPost) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        when {
            posts.isEmpty() && loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp)
            }

            posts.isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "まだ投稿がありません",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "最初の一杯を投稿してみましょう。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(posts, key = { it.id }) { post ->
                    SusutterCard(
                        post = post,
                        imageLoader = imageLoader,
                        onToggleLike = { onToggleLike(post) },
                        onDelete = { onDelete(post) }
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        TextButton(onClick = onRefresh, enabled = !loading) { Text("最新を読み込む") }
                        TextButton(onClick = onLogout) { Text("ログアウト") }
                    }
                }
            }
        }

        if (errorMessage != null && posts.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        ExtendedFloatingActionButton(
            onClick = onCompose,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            icon = { Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null) },
            text = { Text("投稿") }
        )
    }
}

/** 1 投稿分のカード。 */
@Composable
private fun SusutterCard(
    post: SusutterPost,
    imageLoader: ImageLoader,
    onToggleLike: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            val ratio = if (post.width > 0 && post.height > 0) {
                post.width.toFloat() / post.height.toFloat()
            } else {
                4f / 3f
            }
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(SusutterApi.mediaUrl(post.imagePath))
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = "${post.shopName} のラーメン",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio.coerceIn(0.6f, 1.9f))
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            )

            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = post.shopName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (post.category.isNotBlank()) {
                                CategoryChip(category = post.category)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = "${post.author} ・ ${susutterTimestamp(post.createdAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (post.mine) {
                        IconButton(onClick = onDelete) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "この投稿を削除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (post.caption.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = post.caption, style = MaterialTheme.typography.bodyMedium)
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleLike) {
                        Icon(
                            imageVector = if (post.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (post.liked) "いいねを取り消す" else "いいね",
                            tint = if (post.liked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = "${post.likes}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** 投稿画面。 */
@Composable
private fun SusutterCompose(
    currentCoordinates: Coordinates?,
    busy: Boolean,
    errorMessage: String?,
    onCancel: () -> Unit,
    onSubmit: (String, String, Double?, Double?, String, ByteArray) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var imageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var shopName by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var preparing by remember { mutableStateOf(false) }

    val nearestShops = remember(currentCoordinates) {
        currentCoordinates?.let { ShopFinder.findNearestShops(it, 5) }.orEmpty()
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            preparing = true
            scope.launch {
                imageBytes = runCatching { prepareImageBytes(context, uri) }.getOrNull()
                preparing = false
            }
        }
    }

    Column(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .fillMaxSize()
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 260.dp)
                .clickable {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
        ) {
            Box(contentAlignment = Alignment.Center) {
                val uri = selectedUri
                if (uri != null) {
                    AsyncImage(
                        model = uri,
                        contentDescription = "選んだ写真",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Filled.AddPhotoAlternate,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "写真を選ぶ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (preparing) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "店舗",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (nearestShops.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                nearestShops.forEach { shop ->
                    FilterChip(
                        selected = shopName == shop.name,
                        onClick = {
                            shopName = shop.name
                            category = shop.category
                        },
                        label = { Text(shop.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = shopName,
            onValueChange = { shopName = it.take(60) },
            label = { Text("店舗名（一覧に無い場合は入力）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = category,
            onValueChange = { category = it.take(40) },
            label = { Text("カテゴリ（例: 二郎系・家系・醤油）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = caption,
            onValueChange = { caption = it.take(MAX_CAPTION_LENGTH) },
            label = { Text("ひとこと（任意）") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        errorMessage?.let { text ->
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("やめる")
            }
            Button(
                onClick = {
                    val bytes = imageBytes ?: return@Button
                    val shop = shopName.trim()
                    if (shop.isBlank()) return@Button
                    onSubmit(
                        shop,
                        category.trim(),
                        currentCoordinates?.lat,
                        currentCoordinates?.lon,
                        caption.trim(),
                        bytes
                    )
                },
                enabled = !busy && !preparing && imageBytes != null && shopName.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("投稿する")
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

/**
 * 選んだ写真をアップロード用の JPEG にする。
 *
 * 大きすぎる写真だけ縮小し、それ以外はそのまま送る（サーバー側で 1 回だけ再エンコードする）。
 */
private fun prepareImageBytes(context: Context, uri: Uri): ByteArray {
    val raw = context.contentResolver.openInputStream(uri)?.use { readImageLimited(it) }
        ?: error("写真を読み込めませんでした")
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, options)
    val longest = maxOf(options.outWidth, options.outHeight)
    if (raw.size <= 8 * 1024 * 1024 && longest <= 4096) return raw

    val sample = if (longest > 4096) longest / 2560 else 1
    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
    val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOptions)
        ?: error("写真を読み込めませんでした")
    val scale = 2560f / maxOf(bitmap.width, bitmap.height)
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    } else {
        bitmap
    }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 92, out)
    return out.toByteArray()
}

/** 端末から読む写真の上限。細工したファイルや巨大な画像でメモリを食い潰さないため。 */
private const val MAX_PICKED_IMAGE_BYTES = 40 * 1024 * 1024

/** 上限を超えたら読み込みを打ち切る（超過ぶんはメモリに載せない）。 */
private fun readImageLimited(stream: java.io.InputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        if (output.size() + read > MAX_PICKED_IMAGE_BYTES) {
            error("写真のファイルサイズが大きすぎます。別の写真を選んでください")
        }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

private val susutterParser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
    timeZone = TimeZone.getTimeZone("UTC")
}

private val susutterClock = SimpleDateFormat("H:mm", Locale.JAPAN)
private val susutterDate = SimpleDateFormat("M/d", Locale.JAPAN)

/** 投稿の時刻（今日なら時刻、それ以外は日付）。 */
private fun susutterTimestamp(value: String): String {
    val date = runCatching { susutterParser.parse(value.take(19)) }.getOrNull() ?: return ""
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { time = date }
    val sameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) susutterClock.format(date) else susutterDate.format(date)
}

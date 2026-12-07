package win.haya.doko

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Susutter の通信エラー。そのまま画面に出せるメッセージを持つ。 */
internal class SusutterException(message: String) : Exception(message)

internal data class SusutterUser(
    val id: Int,
    val handle: String,
    val displayName: String
)

internal data class SusutterPost(
    val id: Int,
    val shopName: String,
    val category: String,
    val caption: String,
    val author: String,
    val createdAt: String,
    val likes: Int,
    val liked: Boolean,
    val mine: Boolean,
    val width: Int,
    val height: Int,
    /** サーバーが返す相対パス（`/media/12.jpg`）。 */
    val imagePath: String,
    val thumbPath: String
)

internal data class SusutterFeed(val posts: List<SusutterPost>, val nextBefore: Int?)

internal data class SusutterCredentials(val token: String, val user: SusutterUser)

/**
 * Susutter（ラーメン写真の SNS）の API クライアント。
 *
 * 認証はパスキー（WebAuthn）。ログイン後は Bearer トークンで API と画像を読む。
 */
internal object SusutterApi {

    val baseUrl: String = BuildConfig.SUSUTTER_BASE_URL.trimEnd('/')

    /** Bearer を付けてよいホスト。画像 URL の検証にも使う。 */
    val baseHost: String = runCatching { URI(baseUrl).host }.getOrNull().orEmpty()

    private const val TIMEOUT_MS = 20_000

    /** 応答の上限。壊れた応答でメモリを食い潰さないため。 */
    private const val MAX_RESPONSE_BYTES = 1024 * 1024

    /**
     * 画像の URL。API が返す相対パス（`/media/12.jpg`）だけを受け付ける。
     * 別ホストの絶対 URL をそのまま使うと、画像取得の Bearer ヘッダがそのまま渡ってしまう。
     */
    fun mediaUrl(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return ""
        // 先頭が「//」のものはプロトコル相対 URL（別ホスト）なので通さない
        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) return baseUrl + trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return ""
        val sameHost = uri.host?.equals(baseHost, ignoreCase = true) == true
        return if (uri.scheme == "https" && sameHost) trimmed else ""
    }

    suspend fun registerOptions(displayName: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("display_name", displayName)
            val response = request("POST", "/api/v1/register/options", payload, token = null)
            parseOptions(response)
        }

    suspend fun registerVerify(sessionId: String, credentialJson: String): SusutterCredentials =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("session_id", sessionId)
                .put("credential", JSONObject(credentialJson))
            parseAuth(request("POST", "/api/v1/register/verify", payload, token = null))
        }

    suspend fun loginOptions(): Pair<String, String> = withContext(Dispatchers.IO) {
        val response = request("POST", "/api/v1/login/options", JSONObject(), token = null)
        parseOptions(response)
    }

    suspend fun loginVerify(sessionId: String, credentialJson: String): SusutterCredentials =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("session_id", sessionId)
                .put("credential", JSONObject(credentialJson))
            parseAuth(request("POST", "/api/v1/login/verify", payload, token = null))
        }

    suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        runCatching { request("POST", "/api/v1/logout", JSONObject(), token) }
        Unit
    }

    suspend fun feed(token: String, before: Int? = null): SusutterFeed = withContext(Dispatchers.IO) {
        val query = if (before == null) "" else "?before=$before"
        val root = JSONObject(request("GET", "/api/v1/posts$query", null, token))
        val array = root.optJSONArray("posts") ?: JSONArray()
        val posts = (0 until array.length()).map { index -> parsePost(array.getJSONObject(index)) }
        val next = if (root.isNull("next_before")) null else root.optInt("next_before")
        SusutterFeed(posts = posts, nextBefore = next)
    }

    suspend fun createPost(
        token: String,
        shopName: String,
        category: String,
        lat: Double?,
        lon: Double?,
        caption: String
    ): Int = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("shop_name", shopName)
            .put("category", category)
            .put("caption", caption)
        lat?.let { payload.put("lat", it) }
        lon?.let { payload.put("lon", it) }
        JSONObject(request("POST", "/api/v1/posts", payload, token)).getInt("post_id")
    }

    suspend fun uploadImage(token: String, postId: Int, bytes: ByteArray) = withContext(Dispatchers.IO) {
        requestBytes(
            path = "/api/v1/posts/$postId/image",
            body = bytes,
            contentType = "image/jpeg",
            token = token
        )
        Unit
    }

    suspend fun setLike(token: String, postId: Int, liked: Boolean): Int = withContext(Dispatchers.IO) {
        val method = if (liked) "POST" else "DELETE"
        val response = request(method, "/api/v1/posts/$postId/like", JSONObject(), token)
        JSONObject(response).optInt("likes", 0)
    }

    suspend fun deletePost(token: String, postId: Int) = withContext(Dispatchers.IO) {
        request("DELETE", "/api/v1/posts/$postId", JSONObject(), token)
        Unit
    }

    // --- 内部処理 ---------------------------------------------------------

    private fun parseOptions(json: String): Pair<String, String> {
        val root = JSONObject(json)
        return root.getString("session_id") to root.getJSONObject("publicKey").toString()
    }

    private fun parseAuth(json: String): SusutterCredentials {
        val root = JSONObject(json)
        val user = root.getJSONObject("user")
        return SusutterCredentials(
            token = root.getString("token"),
            user = SusutterUser(
                id = user.optInt("id", 0),
                handle = user.optString("handle", ""),
                displayName = user.optString("display_name", "")
            )
        )
    }

    private fun parsePost(item: JSONObject): SusutterPost = SusutterPost(
        id = item.getInt("id"),
        shopName = item.optString("shop_name", ""),
        category = item.optString("category", ""),
        caption = item.optString("caption", ""),
        author = item.optString("author", ""),
        createdAt = item.optString("created_at", ""),
        likes = item.optInt("likes", 0),
        liked = item.optBoolean("liked", false),
        mine = item.optBoolean("mine", false),
        width = item.optInt("width", 0),
        height = item.optInt("height", 0),
        imagePath = item.optString("image_url", ""),
        thumbPath = item.optString("thumb_url", "")
    )

    private fun request(
        method: String,
        path: String,
        payload: JSONObject?,
        token: String?
    ): String {
        val body = payload?.toString()?.toByteArray(Charsets.UTF_8)
        return requestBytes(
            path = path,
            body = body,
            contentType = if (body != null) "application/json; charset=utf-8" else null,
            token = token,
            method = method
        ).toString(Charsets.UTF_8)
    }

    private fun requestBytes(
        path: String,
        body: ByteArray?,
        contentType: String?,
        token: String?,
        method: String = "POST"
    ): ByteArray {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        connection.apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            // Authorization 付きのリクエストで 30x を追うと、トークンが別ホストへ渡る恐れがある
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { stream -> stream.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.use { readLimited(it) } ?: ByteArray(0)
            if (status !in 200..299) {
                throw SusutterException(errorMessageOf(String(responseBody, Charsets.UTF_8), status))
            }
            return responseBody
        } catch (error: SusutterException) {
            throw error
        } catch (error: Exception) {
            throw SusutterException(
                "Susutter に接続できませんでした。通信環境を確認してください。（${error.javaClass.simpleName}）"
            )
        } finally {
            connection.disconnect()
        }
    }

    /** サーバーが返す `{"error": "..."}` を取り出す。 */
    private fun readLimited(stream: InputStream): ByteArray {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = stream.read(chunk)
            if (read == -1) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > MAX_RESPONSE_BYTES) {
                throw SusutterException("サーバーの応答が大きすぎます。")
            }
        }
        return buffer.toByteArray()
    }

    internal fun errorMessageOf(body: String, status: Int): String {
        val detail = runCatching { JSONObject(body).optString("error", "") }.getOrDefault("")
        return when {
            detail.isNotBlank() -> detail
            status == 401 -> "ログインの有効期限が切れました。もう一度パスキーでログインしてください。"
            status == 413 -> "画像が大きすぎます。別の写真を選んでください。"
            status == 429 -> "投稿が多すぎます。しばらく待ってからお試しください。"
            status >= 500 -> "サーバー側で問題が発生しました。時間をおいてお試しください。"
            else -> "通信に失敗しました（HTTP $status）"
        }
    }
}

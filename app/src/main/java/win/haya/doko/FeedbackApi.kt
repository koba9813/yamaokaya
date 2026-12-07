package win.haya.doko

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** 通信・入力の問題でユーザーにそのまま見せられるメッセージを持つ例外。 */
internal class FeedbackException(message: String) : Exception(message)

/** メッセージの種類。API の category と対応する。 */
internal enum class FeedbackCategory(val apiValue: String, val label: String, val description: String) {
    BUG("bug", "不具合", "クラッシュや表示の崩れなど"),
    IDEA("idea", "アイデア", "ほしい機能や改善の提案"),
    OTHER("other", "その他", "それ以外の連絡");
}

/** 店舗の修正申請の種類。API の kind と対応する。 */
internal enum class ShopReportKind(val apiValue: String, val label: String, val description: String) {
    NEW_SHOP("new_shop", "マップにない店舗", "未登録のラーメン店を追加"),
    WRONG_INFO("wrong_info", "情報の誤り", "カテゴリ・店名・場所の訂正"),
    CLOSED("closed", "閉店", "すでに閉店している店舗");
}

internal data class FeedbackMessage(
    val role: String,
    val body: String,
    val createdAt: String
) {
    /** 開発者からの返信かどうか。 */
    val isDeveloper: Boolean get() = role == "dev"
}

internal data class FeedbackThread(
    val id: String,
    val category: String,
    val closed: Boolean,
    val messages: List<FeedbackMessage>
)

/** 店舗の修正申請。座標は「新しい店舗」の場合だけ必須。 */
internal data class ShopReport(
    val kind: ShopReportKind,
    val shopName: String,
    val category: String,
    val coordinates: Coordinates?,
    val comment: String
)

/**
 * フィードバック API のクライアント。
 *
 * 端末ごとに匿名のスレッドを作り、そのトークンだけで自分のやり取りを読み書きする。
 * アカウント・メールアドレス・端末固有 ID は送らない。
 */
internal object FeedbackApi {

    /** 送信先（ビルド設定で差し替えられる）。末尾のスラッシュは取り除いて扱う。 */
    val baseUrl: String = BuildConfig.FEEDBACK_BASE_URL.trimEnd('/')

    private const val TIMEOUT_MS = 15_000

    /** 応答の上限。壊れた応答でメモリを食い潰さないため。 */
    private const val MAX_RESPONSE_BYTES = 1024 * 1024

    /** サーバーが返すスレッド ID の形（URL のパスに混ぜるため、記号は許可しない）。 */
    private val THREAD_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")

    fun threadUrl(threadId: String): String {
        if (!THREAD_ID_PATTERN.matches(threadId)) {
            throw FeedbackException("メッセージを開けませんでした。もう一度お試しください。")
        }
        return "$baseUrl/api/v1/threads/$threadId"
    }

    suspend fun createThread(
        category: FeedbackCategory,
        body: String,
        appVersion: String
    ): StoredThread = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("category", category.apiValue)
            .put("body", body)
            .put("app_version", appVersion)
        val response = request("POST", "$baseUrl/api/v1/threads", payload, token = null)
        parseCreatedThread(response).copy(category = category.apiValue)
    }

    suspend fun fetchThread(thread: StoredThread): FeedbackThread = withContext(Dispatchers.IO) {
        val response = request("GET", threadUrl(thread.id), payload = null, token = thread.token)
        parseThreadResponse(response)
    }

    suspend fun sendMessage(thread: StoredThread, body: String): Unit = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("body", body)
        request("POST", "${threadUrl(thread.id)}/messages", payload, thread.token)
        Unit
    }

    suspend fun submitShopReport(report: ShopReport, appVersion: String): Unit =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("kind", report.kind.apiValue)
                .put("shop_name", report.shopName)
                .put("category", report.category)
                .put("comment", report.comment)
                .put("app_version", appVersion)
            report.coordinates?.let { coordinates ->
                payload.put("lat", coordinates.lat)
                payload.put("lon", coordinates.lon)
            }
            request("POST", "$baseUrl/api/v1/shop-reports", payload, token = null)
            Unit
        }

    // --- 内部処理 -----------------------------------------------------------

    private fun request(
        method: String,
        url: String,
        payload: JSONObject?,
        token: String?
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            // Authorization 付きのリクエストで 30x を追うと、トークンが別ホストへ渡る恐れがある
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }

        try {
            if (payload != null) {
                connection.outputStream.use { stream ->
                    stream.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readLimited(it) }.orEmpty()

            if (status !in 200..299) {
                throw FeedbackException(errorMessageOf(body, status))
            }
            return body
        } catch (error: FeedbackException) {
            throw error
        } catch (error: Exception) {
            throw FeedbackException(
                "サーバーに接続できませんでした。通信環境を確認して、もう一度お試しください。" +
                    "（${error.javaClass.simpleName}）"
            )
        } finally {
            connection.disconnect()
        }
    }

    /** サーバーが返す `{"error": "..."}` を取り出す。無ければステータスコードを示す。 */
    private fun readLimited(stream: InputStream): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = stream.read(chunk)
            if (read == -1) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > MAX_RESPONSE_BYTES) {
                throw FeedbackException("サーバーの応答が大きすぎます。")
            }
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    internal fun errorMessageOf(body: String, status: Int): String {
        val detail = try {
            JSONObject(body).optString("error", "")
        } catch (error: JSONException) {
            ""
        }
        return when {
            detail.isNotBlank() -> detail
            status == 429 -> "投稿が多すぎます。しばらく待ってからお試しください。"
            status >= 500 -> "サーバー側で問題が発生しました。時間をおいてお試しください。"
            else -> "送信に失敗しました（HTTP $status）"
        }
    }

    internal fun parseCreatedThread(json: String): StoredThread {
        val root = JSONObject(json)
        val threadId = root.getString("thread_id")
        return StoredThread(
            id = threadId,
            token = root.getString("token"),
            category = "",
            createdAt = root.optString("created_at", ""),
            lastReadCount = 1
        )
    }

    internal fun parseThreadResponse(json: String): FeedbackThread {
        val root = JSONObject(json)
        val array = root.optJSONArray("messages") ?: JSONArray()
        val messages = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            FeedbackMessage(
                role = item.optString("role", "user"),
                body = item.optString("body", ""),
                createdAt = item.optString("created_at", "")
            )
        }
        return FeedbackThread(
            id = root.optString("thread_id", ""),
            category = root.optString("category", ""),
            closed = root.optBoolean("closed", false),
            messages = messages
        )
    }
}

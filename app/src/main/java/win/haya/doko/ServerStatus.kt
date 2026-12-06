package win.haya.doko

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** 接続を確認できる相手（アプリが使うサーバー）。 */
internal enum class ServerTarget(
    val label: String,
    val description: String
) {
    FEEDBACK("フィードバック API", "メッセージ・店舗情報の修正申請"),
    SUSUTTER("Susutter API", "写真 SNS のログイン・投稿・画像");

    /** 稼働確認の URL。サーバーは `/health` と `/api/v1/health` の両方を受ける。 */
    val healthUrl: String
        get() = when (this) {
            FEEDBACK -> "${FeedbackApi.baseUrl}/health"
            SUSUTTER -> "${SusutterApi.baseUrl}/health"
        }
}

/** 1 つのサーバーに対する接続確認の結果。 */
internal sealed interface ServerCheck {
    /** まだ確認していない。 */
    data object Idle : ServerCheck

    /** 確認中。 */
    data object Checking : ServerCheck

    /** 接続できた。[latencyMs] は応答までの時間、[detail] はサーバーが返した status。 */
    data class Ok(
        val latencyMs: Long,
        val detail: String,
        val checkedAtMillis: Long
    ) : ServerCheck

    /** 接続できなかった。[message] はそのまま画面に出せる日本語。 */
    data class Failed(
        val message: String,
        val checkedAtMillis: Long
    ) : ServerCheck
}

/** 画面に出す 1 行のまとめ。 */
internal fun ServerCheck.summary(): String = when (this) {
    ServerCheck.Idle -> "未確認"
    ServerCheck.Checking -> "確認中…"
    is ServerCheck.Ok -> if (detail.isBlank()) {
        "接続OK・${latencyMs} ms"
    } else {
        "接続OK・${latencyMs} ms（$detail）"
    }

    is ServerCheck.Failed -> message
}

/** 通信エラーを、利用者が読める日本語にする。 */
internal fun networkErrorLabel(error: Exception): String = when (error) {
    is UnknownHostException -> "名前解決に失敗しました（オフライン、または DNS に繋がらない）"
    is SocketTimeoutException -> "応答がありません（タイムアウト）"
    is ConnectException -> "接続を拒否されました"
    is SSLException -> "TLS の検証に失敗しました"
    else -> "通信に失敗しました（${error.javaClass.simpleName}）"
}

/**
 * サーバーの `/health` を叩いて、繋がるかどうかと応答時間を測る。
 *
 * 認証は付けない（`/health` は公開）。診断用なので短いタイムアウトで諦める。
 */
internal object ServerStatusChecker {

    private const val TIMEOUT_MS = 8_000

    suspend fun check(url: String): ServerCheck = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        val checkedAt = System.currentTimeMillis()
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Ramen-is-Doko/health-check")
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
            val latency = (System.nanoTime() - startedAt) / 1_000_000

            if (status !in 200..299) {
                return@withContext ServerCheck.Failed(
                    message = "サーバーが HTTP $status を返しました",
                    checkedAtMillis = checkedAt
                )
            }
            ServerCheck.Ok(
                latencyMs = latency,
                detail = healthDetail(body),
                checkedAtMillis = checkedAt
            )
        } catch (error: Exception) {
            ServerCheck.Failed(
                message = networkErrorLabel(error),
                checkedAtMillis = checkedAt
            )
        } finally {
            connection?.disconnect()
        }
    }

    /** 応答から `status`（と `version` があればそれ）を取り出す。 */
    internal fun healthDetail(body: String): String {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return ""
        val status = json.optString("status", "")
        val version = json.optString("version", "")
        return when {
            status.isNotBlank() && version.isNotBlank() -> "status=$status / version=$version"
            status.isNotBlank() -> "status=$status"
            else -> ""
        }
    }
}

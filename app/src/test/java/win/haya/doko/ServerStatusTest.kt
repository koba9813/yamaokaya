package win.haya.doko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServerStatusTest {

    @Test
    fun healthUrl_pointsAtHealthOfEachServer() {
        assertEquals("${FeedbackApi.baseUrl}/health", ServerTarget.FEEDBACK.healthUrl)
        assertEquals("${SusutterApi.baseUrl}/health", ServerTarget.SUSUTTER.healthUrl)
        assertTrue(ServerTarget.FEEDBACK.healthUrl.startsWith("https://"))
        assertTrue(ServerTarget.SUSUTTER.healthUrl.startsWith("https://"))
    }

    @Test
    fun summary_showsLatencyWhenConnected() {
        val check = ServerCheck.Ok(latencyMs = 128, detail = "status=ok", checkedAtMillis = 1)

        assertEquals("接続OK・128 ms（status=ok）", check.summary())
    }

    @Test
    fun summary_omitsDetailWhenServerSendsNone() {
        val check = ServerCheck.Ok(latencyMs = 42, detail = "", checkedAtMillis = 1)

        assertEquals("接続OK・42 ms", check.summary())
    }

    @Test
    fun summary_showsFailureMessage() {
        val check = ServerCheck.Failed(message = "応答がありません（タイムアウト）", checkedAtMillis = 1)

        assertEquals("応答がありません（タイムアウト）", check.summary())
    }

    @Test
    fun summary_showsPlaceholdersBeforeChecking() {
        assertEquals("未確認", ServerCheck.Idle.summary())
        assertEquals("確認中…", ServerCheck.Checking.summary())
    }

    @Test
    fun healthDetail_readsStatusAndVersion() {
        assertEquals("status=ok", ServerStatusChecker.healthDetail("""{"status":"ok"}"""))
        assertEquals(
            "status=ok / version=V.beta4.0",
            ServerStatusChecker.healthDetail("""{"status":"ok","version":"V.beta4.0"}""")
        )
    }

    @Test
    fun healthDetail_isEmptyForUnexpectedBody() {
        // トンネルが HTML のエラーページを返した場合など
        assertEquals("", ServerStatusChecker.healthDetail("<html>502</html>"))
        assertEquals("", ServerStatusChecker.healthDetail(""))
    }

    @Test
    fun networkErrorLabel_mapsCommonErrors() {
        assertTrue(networkErrorLabel(UnknownHostException()).contains("名前解決"))
        assertTrue(networkErrorLabel(SocketTimeoutException()).contains("タイムアウト"))
        assertTrue(networkErrorLabel(ConnectException()).contains("拒否"))
        assertTrue(networkErrorLabel(IllegalStateException()).contains("IllegalStateException"))
    }
}

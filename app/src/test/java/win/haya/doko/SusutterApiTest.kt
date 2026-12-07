package win.haya.doko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// org.json は Android の実装を使うので Robolectric 上で動かす
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SusutterApiTest {

    @Test
    fun errorMessageOf_prefersServerMessage() {
        val message = SusutterApi.errorMessageOf(
            """{"error":"パスキーの検証に失敗しました"}""",
            400
        )

        assertEquals("パスキーの検証に失敗しました", message)
    }

    @Test
    fun errorMessageOf_mapsUnauthorizedToLoginPrompt() {
        val message = SusutterApi.errorMessageOf("", 401)

        assertTrue(message.isNotBlank())
        assertTrue(message.contains("ログイン"))
    }

    @Test
    fun errorMessageOf_mapsPayloadTooLarge() {
        val message = SusutterApi.errorMessageOf("", 413)

        assertTrue(message.contains("大き"))
    }

    @Test
    fun errorMessageOf_isReadableWhenBodyIsNotJson() {
        // トンネルが返す HTML のエラーページなど（JSON でない）でもメッセージを壊さない
        val message = SusutterApi.errorMessageOf("<html>502 Bad Gateway</html>", 502)

        assertTrue(message.isNotBlank())
        assertTrue(message.contains("サーバー"))
    }

    @Test
    fun mediaUrl_buildsAbsoluteUrlFromRelativePath() {
        val url = SusutterApi.mediaUrl("/media/12.jpg")

        assertTrue(url.startsWith("https://"))
        assertTrue(url.endsWith("/media/12.jpg"))
    }

    @Test
    fun mediaUrl_rejectsOtherHosts() {
        // 別ホストの絶対 URL を通すと、画像取得の Bearer ヘッダがそのまま渡ってしまう
        assertEquals("", SusutterApi.mediaUrl("https://example.com/media/12.jpg"))
        assertEquals("", SusutterApi.mediaUrl("http://susutter.haya.win/media/12.jpg"))
        assertEquals("", SusutterApi.mediaUrl("//example.com/media/12.jpg"))
    }

    @Test
    fun mediaUrl_keepsAbsoluteUrlOnTheSameHost() {
        val absolute = "https://${SusutterApi.baseHost}/media/12.jpg"

        assertEquals(absolute, SusutterApi.mediaUrl(absolute))
    }
}

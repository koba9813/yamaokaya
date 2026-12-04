package win.haya.doko

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FeedbackApiTest {

    @Test
    fun parseCreatedThread_readsIdAndToken() {
        val created = FeedbackApi.parseCreatedThread(
            """{"thread_id":"abc12345","token":"secret-token","created_at":"2026-01-01T00:00:00+00:00"}"""
        )

        assertEquals("abc12345", created.id)
        assertEquals("secret-token", created.token)
        assertEquals("2026-01-01T00:00:00+00:00", created.createdAt)
        assertEquals(1, created.lastReadCount)
    }

    @Test
    fun parseThreadResponse_readsMessagesAndDevRole() {
        val thread = FeedbackApi.parseThreadResponse(
            """
            {"thread_id":"abc12345","category":"bug","closed":false,"created_at":"2026-01-01T00:00:00+00:00",
             "messages":[
               {"id":1,"role":"user","body":"落ちます","created_at":"2026-01-01T00:00:00+00:00"},
               {"id":2,"role":"dev","body":"直しました","created_at":"2026-01-02T00:00:00+00:00"}
             ]}
            """.trimIndent()
        )

        assertEquals("bug", thread.category)
        assertEquals(2, thread.messages.size)
        assertFalse(thread.messages[0].isDeveloper)
        assertTrue(thread.messages[1].isDeveloper)
        assertEquals("直しました", thread.messages[1].body)
    }

    @Test
    fun parseThreadResponse_toleratesMissingMessages() {
        val thread = FeedbackApi.parseThreadResponse("""{"thread_id":"x","category":"idea","closed":true}""")

        assertTrue(thread.closed)
        assertTrue(thread.messages.isEmpty())
    }

    @Test
    fun errorMessageOf_prefersServerDetail() {
        val message = FeedbackApi.errorMessageOf("""{"error":"投稿が多すぎます"}""", 429)

        assertEquals("投稿が多すぎます", message)
    }

    @Test
    fun errorMessageOf_fallsBackForRateLimitAndServerError() {
        assertTrue(FeedbackApi.errorMessageOf("not json", 429).contains("投稿が多すぎます"))
        assertTrue(FeedbackApi.errorMessageOf("", 503).contains("サーバー側"))
        assertTrue(FeedbackApi.errorMessageOf("", 400).contains("400"))
    }

    @Test
    fun threadUrl_pointsAtApiPath() {
        assertTrue(FeedbackApi.threadUrl("abc12345").endsWith("/api/v1/threads/abc12345"))
    }

    @Test
    fun feedbackCategoryOf_mapsApiValuesAndFallsBack() {
        assertEquals(FeedbackCategory.BUG, feedbackCategoryOf("bug"))
        assertEquals(FeedbackCategory.IDEA, feedbackCategoryOf("idea"))
        assertEquals(FeedbackCategory.OTHER, feedbackCategoryOf("unknown"))
    }

    @Test
    fun store_keepsThreadsAndReadCount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("feedback_threads", Context.MODE_PRIVATE).edit().clear().commit()
        val store = FeedbackStore(context)

        store.add(StoredThread("id1", "token1", "bug", "2026-01-01", 1))
        store.add(StoredThread("id2", "token2", "idea", "2026-01-02", 1))
        // 新しいスレッドが先頭に来る
        assertEquals("id2", FeedbackStore(context).threads().first().id)

        store.updateLastReadCount("id1", 4)
        val updated = FeedbackStore(context).threads().first { it.id == "id1" }
        assertEquals(4, updated.lastReadCount)

        // 同じ id を追加し直しても重複しない
        store.add(StoredThread("id1", "token1", "bug", "2026-01-01", 4))
        assertEquals(2, FeedbackStore(context).threads().size)
    }
}

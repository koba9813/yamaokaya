package win.haya.doko

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 端末に保存する自分のスレッド。トークンはサーバー側でハッシュ化して保存される。 */
internal data class StoredThread(
    val id: String,
    val token: String,
    val category: String,
    val createdAt: String,
    /** ユーザーが最後に読んだメッセージ数。開発者の返信の未読判定に使う。 */
    val lastReadCount: Int
) {
    val preview: String get() = category.ifBlank { "メッセージ" }
}

/**
 * 送信済みスレッドを SharedPreferences に保存する。
 *
 * アカウントを作らない代わりに、スレッドごとのトークンを端末内に保持する。
 * アプリを削除するとやり取りも読めなくなる（サーバー側には残る）。
 */
internal class FeedbackStore(context: Context) {

    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun threads(): List<StoredThread> {
        val raw = preferences.getString(KEY_THREADS, null) ?: return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (error: Exception) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id", "")
            val token = item.optString("token", "")
            if (id.isBlank() || token.isBlank()) return@mapNotNull null
            StoredThread(
                id = id,
                token = token,
                category = item.optString("category", ""),
                createdAt = item.optString("created_at", ""),
                lastReadCount = item.optInt("last_read_count", 0)
            )
        }
    }

    fun add(thread: StoredThread) {
        val updated = listOf(thread) + threads().filterNot { it.id == thread.id }
        persist(updated)
    }

    fun updateCategory(threadId: String, category: String) {
        persist(threads().map { if (it.id == threadId) it.copy(category = category) else it })
    }

    fun updateLastReadCount(threadId: String, count: Int) {
        persist(threads().map { if (it.id == threadId) it.copy(lastReadCount = count) else it })
    }

    private fun persist(threads: List<StoredThread>) {
        val array = JSONArray()
        threads.forEach { thread ->
            array.put(
                JSONObject()
                    .put("id", thread.id)
                    .put("token", thread.token)
                    .put("category", thread.category)
                    .put("created_at", thread.createdAt)
                    .put("last_read_count", thread.lastReadCount)
            )
        }
        preferences.edit().putString(KEY_THREADS, array.toString()).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "feedback_threads"
        const val KEY_THREADS = "threads"
    }
}

/** 投稿の種類を、保存済みスレッドの category 文字列から引く。 */
internal fun feedbackCategoryOf(apiValue: String): FeedbackCategory =
    FeedbackCategory.entries.firstOrNull { it.apiValue == apiValue } ?: FeedbackCategory.OTHER

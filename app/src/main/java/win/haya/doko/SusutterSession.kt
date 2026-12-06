package win.haya.doko

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * Susutter のログイン状態（Bearer トークン）を端末に保存する。
 *
 * トークンは Android Keystore の鍵で暗号化する `EncryptedSharedPreferences` に置き、
 * 平文では残さない。暗号化ストレージを作れない端末では、その起動中だけメモリに保持する
 * （平文保存にはフォールバックしない）。サーバー側はトークンのハッシュだけを持ち、30 日で失効する。
 */
internal class SusutterSession(context: Context) {

    private val preferences: SharedPreferences? =
        runCatching { createEncryptedPreferences(context.applicationContext) }.getOrNull()

    // 暗号化ストレージが使えない場合の、起動中だけの保持
    private var memoryToken: String? = null
    private var memoryUser: SusutterUser? = null

    fun token(): String? =
        preferences?.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() } ?: memoryToken

    fun user(): SusutterUser? {
        val raw = preferences?.getString(KEY_USER, null) ?: return memoryUser
        return runCatching {
            val json = JSONObject(raw)
            SusutterUser(
                id = json.optInt("id", 0),
                handle = json.optString("handle", ""),
                displayName = json.optString("display_name", "")
            )
        }.getOrNull()
    }

    fun save(credentials: SusutterCredentials) {
        val user = JSONObject()
            .put("id", credentials.user.id)
            .put("handle", credentials.user.handle)
            .put("display_name", credentials.user.displayName)
        val store = preferences
        if (store == null) {
            memoryToken = credentials.token
            memoryUser = credentials.user
            return
        }
        store.edit()
            .putString(KEY_TOKEN, credentials.token)
            .putString(KEY_USER, user.toString())
            .apply()
    }

    fun clear() {
        memoryToken = null
        memoryUser = null
        preferences?.edit()?.remove(KEY_TOKEN)?.remove(KEY_USER)?.apply()
    }

    private fun createEncryptedPreferences(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFERENCES_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private companion object {
        const val PREFERENCES_NAME = "susutter_session"
        const val KEY_TOKEN = "token"
        const val KEY_USER = "user"
    }
}

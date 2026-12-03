package win.haya.doko

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** アップデートのスキップが 7 日で解除されることの確認。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateCheckWorkerTest {

    private lateinit var context: Context

    private val oneDayMs = 24L * 60 * 60 * 1000

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("update_notify", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun skipVersion_isEffectiveImmediately() {
        UpdateCheckWorker.skipVersion(context, "V.beta3.4")

        assertTrue(UpdateCheckWorker.isVersionSkipped(context, "V.beta3.4"))
    }

    @Test
    fun skipVersion_doesNotApplyToOtherVersions() {
        UpdateCheckWorker.skipVersion(context, "V.beta3.4")

        assertFalse(UpdateCheckWorker.isVersionSkipped(context, "V.beta3.5"))
    }

    @Test
    fun skipVersion_stillEffectiveBeforeSevenDays() {
        val skippedAt = 1_000_000_000_000L
        UpdateCheckWorker.skipVersion(context, "V.beta3.4", skippedAt)

        assertTrue(
            UpdateCheckWorker.isVersionSkipped(
                context,
                "V.beta3.4",
                skippedAt + 6 * oneDayMs
            )
        )
    }

    @Test
    fun skipVersion_isClearedAfterSevenDays() {
        val skippedAt = 1_000_000_000_000L
        UpdateCheckWorker.skipVersion(context, "V.beta3.4", skippedAt)

        val afterExpiry = skippedAt + 7 * oneDayMs + 1
        assertFalse(UpdateCheckWorker.isVersionSkipped(context, "V.beta3.4", afterExpiry))

        // 解除後は記録が消えており、後の時刻でも再びスキップ済みにはならない
        assertFalse(
            UpdateCheckWorker.isVersionSkipped(
                context,
                "V.beta3.4",
                afterExpiry + oneDayMs
            )
        )
    }
}

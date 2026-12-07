package win.haya.doko

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** ホーム画面の上に重ねて開く画面。 */
internal sealed interface AppScreen {
    data object Main : AppScreen
    data object Settings : AppScreen
    data object Maps : AppScreen
    data object Information : AppScreen
    data object Feedback : AppScreen
    data object Favorites : AppScreen

    /**
     * Susutter（ラーメン写真の SNS）。
     *
     * 今はどこからも開けない（ホームのボタンを外してある）。実装を戻すときは
     * ホームの右上にこの画面へ遷移するボタンを足す。
     */
    data object Susutter : AppScreen

    /** 使い方と権限の案内（初回起動と設定から開く）。 */
    data object Tutorial : AppScreen

    /** 店舗情報の修正申請。[target] は申請対象の店舗。 */
    data class ShopReport(val target: ShopInfo) : AppScreen

    /** マップにない店舗の追加。[coordinates] を渡すとその位置を初期値にする。 */
    data class AddShop(val coordinates: Coordinates?) : AppScreen
}

/**
 * 画面遷移のアニメーション。
 *
 * ホーム画面は常に下に残したまま、開いた画面を右からスライドさせて重ねる。
 * 戻るときは逆方向へ抜けていくので、どちらへ移動したかが分かる。
 */
@Composable
internal fun ScreenTransitionHost(
    screen: AppScreen,
    content: @Composable (AppScreen) -> Unit
) {
    // ホーム画面のときは上に重ねるものが無いので null で表す
    val overlay = if (screen is AppScreen.Main) null else screen

    AnimatedContent(
        targetState = overlay,
        transitionSpec = {
            if (targetState != null) {
                // 開く: 右から入り、下の画面は少し暗く沈む
                (
                    slideInHorizontally(animationSpec = tween(320)) { fullWidth -> fullWidth } +
                        fadeIn(animationSpec = tween(200))
                    ).togetherWith(fadeOut(animationSpec = tween(120)))
            } else {
                // 閉じる: 右へ抜ける
                fadeIn(animationSpec = tween(120)).togetherWith(
                    slideOutHorizontally(animationSpec = tween(280)) { fullWidth -> fullWidth } +
                        fadeOut(animationSpec = tween(200))
                )
            }
        },
        label = "screenTransition"
    ) { target ->
        if (target == null) {
            Box(modifier = Modifier.fillMaxSize())
        } else {
            content(target)
        }
    }
}

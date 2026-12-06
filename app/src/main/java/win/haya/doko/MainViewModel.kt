package win.haya.doko

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.Location
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    private val favoriteStore = FavoriteStore(application)
    private val localShopStore = LocalShopStore(application)
    private val notificationPrefs: SharedPreferences =
        application.getSharedPreferences(PREFS_NOTIFICATION, Context.MODE_PRIVATE)

    private val _appSettings = mutableStateOf(settingsRepository.getSettings())
    val appSettings: State<AppSettings> = _appSettings

    private val _nearestShop = mutableStateOf<ShopInfo?>(null)
    val nearestShop: State<ShopInfo?> = _nearestShop

    private val _nearestShops = mutableStateOf<List<ShopInfo>>(emptyList())
    val nearestShops: State<List<ShopInfo>> = _nearestShops

    /** ホーム画面に距離と方角を出す店舗（お気に入り優先・手動選択を反映したもの）。 */
    private val _displayShop = mutableStateOf<ShopInfo?>(null)
    val displayShop: State<ShopInfo?> = _displayShop

    private val _displaySource = mutableStateOf(ShopDisplaySource.NEAREST)
    val displaySource: State<ShopDisplaySource> = _displaySource

    private val _favorites = mutableStateOf(favoriteStore.favorites())
    val favorites: State<List<FavoriteShop>> = _favorites

    /** お気に入りを現在地からの距離つきで解決したもの（近い順）。 */
    private val _favoriteShops = mutableStateOf<List<ShopInfo>>(emptyList())
    val favoriteShops: State<List<ShopInfo>> = _favoriteShops

    /** お気に入りのキー → 現在地から一番近い実店舗（系列店は系列の中で一番近い店）。 */
    private val _resolvedFavorites = mutableStateOf<Map<String, ShopInfo>>(emptyMap())
    val resolvedFavorites: State<Map<String, ShopInfo>> = _resolvedFavorites

    /** ピンの描画で使うお気に入り判定の索引（設定を毎回読み直さないため）。 */
    private val _favoriteLookup = mutableStateOf(FavoriteLookup.of(favoriteStore.favorites()))
    val favoriteLookup: State<FavoriteLookup> = _favoriteLookup

    private val _favoriteFirst = mutableStateOf(favoriteStore.isFavoriteFirst)
    val favoriteFirst: State<Boolean> = _favoriteFirst

    /** この端末で追加した店舗（同梱データに無いラーメン店）。 */
    private val _localShops = mutableStateOf(localShopStore.shops())
    val localShops: State<List<LocalShop>> = _localShops

    /** 近い店舗リストから手動で選んだ店舗。null なら自動で選ぶ。 */
    private var manualShop: ShopInfo? = null

    private val _currentCoordinates = mutableStateOf<Coordinates?>(null)
    val currentCoordinates: State<Coordinates?> = _currentCoordinates

    private val _headingDegrees = mutableFloatStateOf(0f)
    val headingDegrees: State<Float> = _headingDegrees

    private val _isLoading = mutableStateOf(false)
    val isLoading: State<Boolean> = _isLoading

    private val _errorMessage = mutableStateOf<String?>(null)
    val errorMessage: State<String?> = _errorMessage

    private var stopLocation: (() -> Unit)? = null
    private var stopHeading: (() -> Unit)? = null

    init {
        loadShops()
        if (hasLocationPermission(application)) {
            _isLoading.value = true
            subscribeLocationAndHeading()
        }
    }

    /** 同梱の店舗データを読み込み、読み込み後に最新の現在地で再計算する。 */
    private fun loadShops() {
        if (ShopFinder.isLoaded()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ShopFinder.load(getApplication()) }
            val current = _currentCoordinates.value
            if (current != null) {
                applyNearestShops(current)
                _isLoading.value = false
            }
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        val oldInterval = _appSettings.value.locationUpdateIntervalSeconds
        val oldTracker = _appSettings.value.trackerNotificationEnabled

        _appSettings.value = newSettings
        settingsRepository.save(newSettings)

        if (oldInterval != newSettings.locationUpdateIntervalSeconds) {
            restartLocationUpdates()
        }

        if (oldTracker != newSettings.trackerNotificationEnabled) {
            updateTrackerServiceState()
        }
    }

    fun onPermissionGranted() {
        _errorMessage.value = null
        restartLocationUpdates()
    }

    fun onPermissionDenied() {
        _errorMessage.value = "位置情報の許可が必要です。"
        _nearestShop.value = null
        _displayShop.value = null
        // 現在地が失われたので、古い「近い店舗」も残さない
        _nearestShops.value = emptyList()
        _isLoading.value = false
    }

    fun retryLocation() {
        _errorMessage.value = null
        restartLocationUpdates()
    }

    private fun restartLocationUpdates() {
        stopLocationUpdates()
        if (!hasLocationPermission(getApplication())) return
        _isLoading.value = true
        subscribeLocationAndHeading()
    }

    private fun stopLocationUpdates() {
        stopLocation?.invoke()
        stopHeading?.invoke()
        stopLocation = null
        stopHeading = null
    }

    private fun subscribeLocationAndHeading() {
        val context = getApplication<Application>()
        val intervalMs = _appSettings.value.locationUpdateIntervalSeconds * 1000L

        stopLocation = startLocationUpdates(
            context = context,
            minIntervalMs = intervalMs,
            onLocation = { location -> handleLocationUpdate(location) },
            onFailure = { msg ->
                _errorMessage.value = msg
                _isLoading.value = false
            }
        )

        stopHeading = startHeadingUpdates(context) { heading ->
            _headingDegrees.floatValue = heading
        }
    }

    private fun handleLocationUpdate(location: Location) {
        val current = Coordinates(location.latitude, location.longitude)
        _currentCoordinates.value = current

        // 店舗データの読み込みが終わるまでは検索できない。読み込み後に applyNearestShops が走る。
        if (!ShopFinder.isLoaded()) return

        applyNearestShops(current)
        _isLoading.value = false

        val nearest = _nearestShop.value
        if (nearest != null && nearest.distanceMeters <= _appSettings.value.proximityNotificationRadiusMeters.toFloat()) {
            if (_appSettings.value.proximityNotificationEnabled) {
                maybeSendKokoNotification(nearest.name)
            }
        }

        if (_appSettings.value.trackerNotificationEnabled) {
            ensureDistanceTrackerRunning(getApplication())
        }

        RamenWidgetProvider.updateAllWidgets(getApplication())
    }

    private fun applyNearestShops(current: Coordinates) {
        val nearestShops = ShopFinder.findNearestShops(current, NEARBY_SHOP_LIMIT)
        _nearestShops.value = nearestShops
        _nearestShop.value = nearestShops.firstOrNull()
        refreshFavorites(current)
        updateDisplayShop(current)
    }

    /** お気に入りを現在地からの距離つきで解決する（系列店はその中で一番近い店）。 */
    private fun refreshFavorites(current: Coordinates) {
        val favorites = favoriteStore.favorites()
        _favorites.value = favorites
        _favoriteLookup.value = FavoriteLookup.of(favorites)
        val resolved = favorites.mapNotNull { favorite ->
            resolveFavorite(favorite, current)?.let { favorite.key to it }
        }
        _resolvedFavorites.value = resolved.toMap()
        _favoriteShops.value = resolved.map { it.second }.sortedBy { it.distanceMeters }
    }

    private fun resolveFavorite(favorite: FavoriteShop, current: Coordinates): ShopInfo? {
        val chain = favorite.chain
        if (chain != null) return ShopFinder.findNearestShopOfChain(chain, current)
        val coordinates = favorite.coordinates ?: return null
        return ShopFinder.toShopInfo(
            RegisteredShop(coordinates, favorite.name, favorite.category),
            current
        )
    }

    /** 表示する店舗を決める。手動選択 > お気に入り優先 > 最寄り、の順。 */
    private fun updateDisplayShop(current: Coordinates) {
        val manual = manualShop
        if (manual != null) {
            _displayShop.value = ShopFinder.toShopInfo(
                RegisteredShop(manual.coordinates, manual.name, manual.category),
                current
            )
            _displaySource.value = ShopDisplaySource.MANUAL
            return
        }

        val favorite = _favoriteShops.value.firstOrNull()
        if (_favoriteFirst.value && favorite != null) {
            _displayShop.value = favorite
            _displaySource.value = ShopDisplaySource.FAVORITE
        } else {
            _displayShop.value = _nearestShop.value
            _displaySource.value = ShopDisplaySource.NEAREST
        }
    }

    /** 近い店舗リストから店舗を選ぶ。null で自動選択に戻す。 */
    fun selectShop(shop: ShopInfo?) {
        manualShop = shop
        _currentCoordinates.value?.let { updateDisplayShop(it) }
    }

    /** お気に入り優先と最寄り優先を切り替える。 */
    fun setFavoriteFirst(enabled: Boolean) {
        favoriteStore.isFavoriteFirst = enabled
        _favoriteFirst.value = enabled
        _currentCoordinates.value?.let { updateDisplayShop(it) }
    }

    /** 店舗がお気に入りに入っているか（チェーンは系列店すべてが対象）。 */
    fun isFavorite(shop: ShopInfo): Boolean {
        val chain = ShopFinder.chainOf(shop.name)
        if (chain != null &&
            favoriteStore.contains(FavoriteShop.ofChain(chain, shop.name, shop.category).key)
        ) {
            return true
        }
        return favoriteStore.contains(FavoriteShop.ofShop(shop.name, shop.coordinates, shop.category).key)
    }

    /** チェーン名（チェーン店でなければ null）。 */
    fun chainOf(shop: ShopInfo): String? = ShopFinder.chainOf(shop.name)

    /** 系列店の店舗数。 */
    fun chainShopCount(chain: String): Int = ShopFinder.countChainShops(chain)

    /**
     * お気に入りの登録と解除。
     * [chainWide] が true でチェーン店なら、系列店すべてをまとめて登録する。
     */
    fun toggleFavorite(shop: ShopInfo, chainWide: Boolean) {
        val chain = ShopFinder.chainOf(shop.name)
        val target = if (chainWide && chain != null) {
            FavoriteShop.ofChain(chain, shop.name, shop.category)
        } else {
            FavoriteShop.ofShop(shop.name, shop.coordinates, shop.category)
        }

        if (favoriteStore.contains(target.key)) {
            favoriteStore.remove(target.key)
        } else {
            favoriteStore.add(target)
        }

        _currentCoordinates.value?.let { current ->
            refreshFavorites(current)
            updateDisplayShop(current)
        }
    }

    fun removeFavorite(key: String) {
        favoriteStore.remove(key)
        _currentCoordinates.value?.let { current ->
            refreshFavorites(current)
            updateDisplayShop(current)
        }
    }

    /**
     * 同梱データに無い店舗を登録する。
     *
     * 追加した店舗は [ShopFinder] 経由で近い店舗リスト・地図・ウィジェットにそのまま出る。
     * 登録後はホーム画面の表示をその店舗に切り替える。同じ店舗が登録済みなら false。
     */
    fun addLocalShop(name: String, coordinates: Coordinates, category: String): Boolean {
        val shop = LocalShop.atCurrentLocation(name, coordinates, category)
        if (!ShopFinder.addLocalShop(getApplication(), shop)) return false

        _localShops.value = localShopStore.shops()
        val current = _currentCoordinates.value ?: return true
        applyNearestShops(current)
        selectShop(ShopFinder.toShopInfo(shop.toRegisteredShop(), current))
        return true
    }

    /** 追加した店舗を削除する。 */
    fun removeLocalShop(key: String) {
        ShopFinder.removeLocalShop(getApplication(), key)
        _localShops.value = localShopStore.shops()

        val current = _currentCoordinates.value ?: return
        if (manualShop?.userAdded == true) manualShop = null
        applyNearestShops(current)
    }

    /** お気に入りから系列店を選ぶ（ホーム画面の表示を切り替える）。 */
    fun selectFavorite(favorite: FavoriteShop) {
        val current = _currentCoordinates.value ?: return
        val shop = resolveFavorite(favorite, current) ?: return
        selectShop(shop)
    }

    private fun maybeSendKokoNotification(shopName: String) {
        val now = System.currentTimeMillis()
        val lastShop = notificationPrefs.getString(KEY_LAST_KOKO_SHOP, null)
        val lastTime = notificationPrefs.getLong(KEY_LAST_KOKO_TIME, 0L)

        if (lastShop == shopName && now - lastTime < KOKO_NOTIFICATION_COOLDOWN_MS) {
            return
        }

        sendKokoNotification(getApplication())

        notificationPrefs.edit()
            .putString(KEY_LAST_KOKO_SHOP, shopName)
            .putLong(KEY_LAST_KOKO_TIME, now)
            .apply()
    }

    private fun updateTrackerServiceState() {
        val context = getApplication<Application>()
        if (_appSettings.value.trackerNotificationEnabled) {
            ensureDistanceTrackerRunning(context)
        } else {
            context.stopService(Intent(context, DistanceTrackerService::class.java))
            setTrackerRunningFlag(context, false)
        }
    }

    private fun ensureDistanceTrackerRunning(context: Context) {
        if (!isDistanceTrackerRunning(context)) {
            startDistanceTrackerService(context)
            setTrackerRunningFlag(context, true)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopLocationUpdates()
    }

    companion object {
        /** ホーム画面の「近い店舗」に出す件数。 */
        internal const val NEARBY_SHOP_LIMIT = 15

        private const val PREFS_NOTIFICATION = "notification_state"
        private const val KEY_LAST_KOKO_SHOP = "last_koko_shop"
        private const val KEY_LAST_KOKO_TIME = "last_koko_time"
        private const val KOKO_NOTIFICATION_COOLDOWN_MS = 5 * 60 * 1000L
    }
}

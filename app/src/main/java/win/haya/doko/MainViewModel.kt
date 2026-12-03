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
    private val notificationPrefs: SharedPreferences =
        application.getSharedPreferences(PREFS_NOTIFICATION, Context.MODE_PRIVATE)

    private val _appSettings = mutableStateOf(settingsRepository.getSettings())
    val appSettings: State<AppSettings> = _appSettings

    private val _nearestShop = mutableStateOf<ShopInfo?>(null)
    val nearestShop: State<ShopInfo?> = _nearestShop

    private val _nearestShops = mutableStateOf<List<ShopInfo>>(emptyList())
    val nearestShops: State<List<ShopInfo>> = _nearestShops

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
        val nearestShops = ShopFinder.findNearestShops(current, 5)
        _nearestShops.value = nearestShops
        _nearestShop.value = nearestShops.firstOrNull()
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
        private const val PREFS_NOTIFICATION = "notification_state"
        private const val KEY_LAST_KOKO_SHOP = "last_koko_shop"
        private const val KEY_LAST_KOKO_TIME = "last_koko_time"
        private const val KOKO_NOTIFICATION_COOLDOWN_MS = 5 * 60 * 1000L
    }
}

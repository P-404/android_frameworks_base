/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.tiles

import android.app.AlarmManager.AlarmClockInfo
import android.app.PendingIntent
import android.app.smartspace.SmartspaceTarget
import android.app.smartspace.uitemplatedata.HeadToHeadTemplateData
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.app.SearchManager
import android.content.ContentUris
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import android.view.View
import androidx.core.graphics.drawable.toBitmap
import android.widget.Button
import com.android.internal.jank.InteractionJankMonitor
import com.android.internal.logging.MetricsLogger
import com.android.keyguard.KeyguardUpdateMonitor
import com.android.keyguard.KeyguardUpdateMonitorCallback
import com.android.settingslib.bluetooth.CachedBluetoothDevice
import com.android.systemui.animation.Expandable
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.plugins.FalsingManager
import com.android.systemui.plugins.keyguard.data.model.WeatherData
import com.android.systemui.plugins.qs.QSTile
import com.android.systemui.plugins.statusbar.StatusBarStateController
import com.android.systemui.qs.QSHost
import com.android.systemui.qs.QsEventLogger
import com.android.systemui.qs.fresh.FreshSmartspace
import com.android.systemui.qs.logging.QSLogger
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.qs.tileimpl.QSTileImpl
import com.android.systemui.res.R
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.promoted.shared.model.PromotedNotificationContentModel.When
import com.android.systemui.statusbar.notification.shared.ActiveNotificationModel
import com.android.systemui.statusbar.policy.BatteryController
import com.android.systemui.statusbar.policy.BluetoothController
import com.android.systemui.statusbar.policy.NextAlarmController
import java.util.Calendar
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** P404: a 2x2 live QS widget (earbuds, weather, alarm, battery); this gathers its data. */
class SmartTile
@Inject
constructor(
    host: QSHost,
    uiEventLogger: QsEventLogger,
    @Background backgroundLooper: Looper,
    @Main mainHandler: Handler,
    private val falsingManager: FalsingManager,
    metricsLogger: MetricsLogger,
    statusBarStateController: StatusBarStateController,
    activityStarter: ActivityStarter,
    qsLogger: QSLogger,
    private val userTracker: UserTracker,
    private val bluetoothController: BluetoothController,
    private val batteryController: BatteryController,
    nextAlarmController: NextAlarmController,
    private val keyguardUpdateMonitor: KeyguardUpdateMonitor,
    activeNotificationsInteractor: ActiveNotificationsInteractor,
    @Application applicationScope: CoroutineScope,
) :
    QSTileImpl<SmartTile.SmartState>(
        host,
        uiEventLogger,
        backgroundLooper,
        mainHandler,
        falsingManager,
        metricsLogger,
        statusBarStateController,
        activityStarter,
        qsLogger,
    ) {

    /** The tile's cards; [Live] ones come and go with their activities. */
    sealed interface Card {
        /** Stable and saveable: the pager's key. */
        val id: String

        data object Buds : Card {
            override val id = "buds"
        }

        data object Weather : Card {
            override val id = "weather"
        }

        data object Alarm : Card {
            override val id = "alarm"
        }

        data object Battery : Card {
            override val id = "battery"
        }

        /** A live activity: an app's Live Update or a smartspace card (sports, flights...). */
        data class Live(val key: String) : Card {
            override val id = "live:$key"
        }
    }

    /** A head-to-head smartspace card (a match): both sides' logos and scores. */
    data class Versus(
        val firstIcon: Bitmap?,
        val firstText: String?,
        val secondIcon: Bitmap?,
        val secondText: String?,
    )

    /** A live card's content. */
    data class LiveItem(
        val key: String,
        val title: String?,
        val text: String?,
        val detail: String?,
        /** Short text to show large ("5 min"), if any. */
        val critical: String?,
        /** A running time's base (SystemClock.elapsedRealtime), or [NO_CHRONOMETER]. */
        val chronometerBase: Long,
        val countDown: Boolean,
        /** 0..1, [NO_PROGRESS] or [INDETERMINATE]. */
        val progress: Float,
        val icon: Bitmap?,
        /** Whether [icon] is a glyph to tint (else an image in its own colours). */
        val iconTint: Boolean,
        val versus: Versus?,
        val pendingIntent: PendingIntent?,
        val intent: Intent?,
        /** The smartspace feature of the card (or [NO_FEATURE]): what [directIntent] opens. */
        val feature: Int = NO_FEATURE,
    )

    /** The card the tile shows, so a click without a card (accessibility) opens that one. */
    @Volatile var shownCard: Card = Card.Battery

    @Volatile private var nextAlarm: AlarmClockInfo? = null
    @Volatile private var weather: WeatherData? = null
    @Volatile private var budsAddress: String? = null
    @Volatile private var batteryLevel = -1
    @Volatile private var pluggedIn = false
    @Volatile private var charging = false
    @Volatile private var powerSave = false
    @Volatile private var estimate: String? = null
    @Volatile private var promoted: List<ActiveNotificationModel> = emptyList()
    @Volatile private var smartspaceTargets: List<SmartspaceTarget> = emptyList()
    @Volatile private var live: List<LiveItem> = emptyList()

    // Icons, loaded on the background handler only.
    private val appIcons = HashMap<String, Bitmap?>()
    private val smartspaceIcons = WeakHashMap<Icon, Bitmap?>()
    // The tile shows icons in a 56dp box: rendered at that size, not stretched.
    private val iconSize = (56 * mContext.resources.displayMetrics.density).toInt()

    // Bluetooth registrations are made and dropped on the background handler only.
    private var budsDevice: CachedBluetoothDevice? = null
    private var budsMetadataRegistered = false

    private val alarmCallback =
        NextAlarmController.NextAlarmChangeCallback { info ->
            nextAlarm = info
            refreshState()
        }

    private val bluetoothCallback =
        object : BluetoothController.Callback {
            override fun onBluetoothStateChange(enabled: Boolean) = refreshState()

            override fun onBluetoothDevicesChanged() = refreshState()
        }

    private val batteryCallback =
        object : BatteryController.BatteryStateChangeCallback {
            override fun onBatteryLevelChanged(level: Int, pluggedIn: Boolean, charging: Boolean) {
                val levelChanged = level != batteryLevel || pluggedIn != this@SmartTile.pluggedIn
                batteryLevel = level
                this@SmartTile.pluggedIn = pluggedIn
                this@SmartTile.charging = charging
                if (levelChanged) fetchEstimate()
                refreshState()
            }

            override fun onPowerSaveChanged(isPowerSave: Boolean) {
                powerSave = isPowerSave
                refreshState()
            }
        }

    // KeyguardUpdateMonitor keeps callbacks weakly; this field keeps it alive with the tile.
    private val weatherCallback =
        object : KeyguardUpdateMonitorCallback() {
            override fun onWeatherDataChanged(data: WeatherData) {
                weather = data
                refreshState()
            }

            // Live Updates show their public version while the device is locked.
            override fun onKeyguardVisibilityChanged(visible: Boolean) = refreshState()
        }

    private val backgroundExecutor = Executor { mHandler.post(it) }

    private val budsCallback = CachedBluetoothDevice.Callback { refreshState() }

    private val budsMetadataListener =
        BluetoothAdapter.OnMetadataChangedListener { _, _, _ -> refreshState() }

    private val smartspaceListener = Runnable {
        smartspaceTargets = FreshSmartspace.getTargets()
        refreshState()
    }

    private val promotedJob: Job =
        applicationScope.launch {
            activeNotificationsInteractor.promotedOngoingNotifications.collect {
                promoted = it
                refreshState()
            }
        }

    init {
        nextAlarmController.observe(this, alarmCallback)
        bluetoothController.observe(this, bluetoothCallback)
        batteryController.observe(this, batteryCallback)
        // Weather only arrives when the lockscreen's smartspace session updates, mostly while
        // Quick Settings is closed, so it is kept from the start rather than while listening.
        mUiHandler.post {
            keyguardUpdateMonitor.registerCallback(weatherCallback)
            FreshSmartspace.addListener(smartspaceListener)
            smartspaceListener.run()
        }
    }

    override fun handleSetListening(listening: Boolean) {
        super.handleSetListening(listening)
        if (listening) fetchEstimate()
    }

    override fun handleDestroy() {
        super.handleDestroy()
        dropBuds()
        promotedJob.cancel()
        mUiHandler.post {
            keyguardUpdateMonitor.removeCallback(weatherCallback)
            FreshSmartspace.removeListener(smartspaceListener)
        }
    }

    private fun fetchEstimate() {
        batteryController.getEstimatedTimeRemainingString { value ->
            if (value != estimate) {
                estimate = value
                refreshState()
            }
        }
    }

    override fun newTileState(): SmartState =
        SmartState().apply {
            handlesLongClick = false
            expandedAccessibilityClassName = Button::class.java.name
        }

    override fun handleUpdateState(state: SmartState, arg: Any?) {
        state.label = tileLabel
        state.icon = maybeLoadResourceIcon(R.drawable.ic_qs_smart)
        state.state = Tile.STATE_ACTIVE

        val buds = connectedAudioDevice()
        trackBuds(buds)
        budsAddress = buds?.address
        if (buds != null) {
            val levels = buds.batteryLevelsInfo
            state.budsName = buds.name
            state.budsLeft = levels?.leftBatteryLevel.known()
            state.budsRight = levels?.rightBatteryLevel.known()
            state.budsCase = levels?.caseBatteryLevel.known()
            state.budsOverall = levels?.overallBatteryLevel.known()
        } else {
            state.budsName = null
            state.budsLeft = -1
            state.budsRight = -1
            state.budsCase = -1
            state.budsOverall = -1
        }

        val weather = weather
        state.weatherTemperature = weather?.temperature
        state.weatherCelsius = weather?.useCelsius ?: false
        state.weatherDescription = weather?.description
        state.weatherIcon = weather?.state?.id ?: 0
        state.weatherImage = if (weather != null) smartspaceWeatherImage() else null

        val alarm = nextAlarm
        state.alarmTime = alarm?.let { formatAlarmTime(it.triggerTime) }
        state.alarmDay = alarm?.let { formatAlarmDay(it.triggerTime) }

        state.batteryLevel = batteryLevel
        state.batteryCharging = charging
        state.batteryPluggedIn = pluggedIn
        state.batterySaver = powerSave
        state.batteryEstimate = if (pluggedIn) null else estimate
        val liveItems = notificationLive(keyguardUpdateMonitor.isKeyguardVisible) + smartspaceLive()
        live = liveItems
        state.live = liveItems

        state.secondaryLabel = state.summary(mContext.resources)
        state.contentDescription = "${state.label}, ${state.secondaryLabel}"
    }

    /** Live Updates (promoted ongoing notifications), the public version while [locked]. */
    private fun notificationLive(locked: Boolean): List<LiveItem> =
        promoted.mapNotNull { model ->
            val models = model.promotedContent ?: return@mapNotNull null
            val content = if (locked) models.publicVersion else models.privateVersion
            val appName = (content.appName ?: model.appName).toString().takeIf { it.isNotBlank() }
            val title = content.title?.toString()?.takeIf { it.isNotBlank() }
            val chronometer = content.time as? When.Chronometer
            val progress =
                content.newProgress?.let {
                    when {
                        it.isIndeterminate -> INDETERMINATE
                        it.progressMax > 0 -> it.progress.toFloat() / it.progressMax
                        else -> NO_PROGRESS
                    }
                }
                    ?: content.oldProgress?.let {
                        when {
                            it.isIndeterminate -> INDETERMINATE
                            it.max > 0 -> it.progress.toFloat() / it.max
                            else -> NO_PROGRESS
                        }
                    }
                    ?: NO_PROGRESS
            LiveItem(
                key = "notification:${model.key}",
                title = title ?: appName,
                text = content.text?.toString()?.takeIf { it.isNotBlank() },
                detail = if (title != null) appName else null,
                critical = content.shortCriticalText?.takeIf { it.isNotBlank() },
                chronometerBase = chronometer?.elapsedRealtimeMillis ?: NO_CHRONOMETER,
                countDown = chronometer?.isCountDown ?: false,
                progress = progress.coerceIn(INDETERMINATE, 1f),
                icon = appIcon(model.packageName),
                iconTint = false,
                versus = null,
                pendingIntent = model.contentIntent,
                intent = null,
            )
        }

    /**
     * Google's own icon for the current weather, as smartspace delivers it with its weather card
     * (what the lockscreen shows); null if the card has none (the tile then draws its glyph).
     */
    private fun smartspaceWeatherImage(): Bitmap? {
        val target = smartspaceWeather() ?: return null
        val template = target.templateData
        val icon =
            template?.subtitleItem?.icon?.icon
                ?: template?.primaryItem?.icon?.icon
                ?: target.headerAction?.icon
                ?: target.baseAction?.icon
        val image = icon?.let(::smartspaceIcon)
        if (image == null) Log.d(TAG, "Smartspace weather card has no icon; drawing the glyph")
        return image
    }

    private fun smartspaceWeather(): SmartspaceTarget? {
        val now = System.currentTimeMillis()
        return smartspaceTargets.firstOrNull {
            it.featureType == SmartspaceTarget.FEATURE_WEATHER &&
                it.creationTimeMillis <= now &&
                (it.expiryTimeMillis <= 0L || now < it.expiryTimeMillis)
        }
    }

    /** What the lockscreen's weather opens (LockscreenSmartspaceController: headerAction). */
    private fun smartspaceWeatherIntent(): Intent? = smartspaceWeather()?.headerAction?.intent

    /** The smartspace session's live cards (sports, flights, deliveries...), current ones only. */
    private fun smartspaceLive(): List<LiveItem> {
        val now = System.currentTimeMillis()
        val user = userTracker.userHandle
        return smartspaceTargets
            .filter { target ->
                target.featureType in LIVE_FEATURES &&
                    target.creationTimeMillis <= now &&
                    (target.expiryTimeMillis <= 0L || now < target.expiryTimeMillis) &&
                    (target.userHandle == null || target.userHandle == user)
            }
            .mapNotNull { it.toLive() }
    }

    private fun SmartspaceTarget.toLive(): LiveItem? {
        val header = headerAction
        val template = templateData
        val match = template as? HeadToHeadTemplateData
        val versus =
            match?.let {
                Versus(
                    it.headToHeadFirstCompetitorIcon?.icon?.let(::smartspaceIcon),
                    it.headToHeadFirstCompetitorText?.text?.toString(),
                    it.headToHeadSecondCompetitorIcon?.icon?.let(::smartspaceIcon),
                    it.headToHeadSecondCompetitorText?.text?.toString(),
                )
            }
        val title =
            (match?.headToHeadTitle?.text ?: template?.primaryItem?.text?.text ?: header?.title)
                ?.toString()
                ?.takeIf { it.isNotBlank() }
        val text =
            (template?.subtitleItem?.text?.text ?: header?.subtitle)
                ?.toString()
                ?.takeIf { it.isNotBlank() }
        val detail =
            (template?.supplementalLineItem?.text?.text
                    ?: template?.subtitleSupplementalItem?.text?.text)
                ?.toString()
                ?.takeIf { it.isNotBlank() }
        if (title == null && text == null && versus == null) return null
        val iconItem = template?.subtitleItem?.icon ?: template?.primaryItem?.icon
        val icon = iconItem?.icon ?: header?.icon
        val tap =
            match?.headToHeadAction
                ?: template?.primaryItem?.tapAction
                ?: template?.subtitleItem?.tapAction
        val pendingIntent = tap?.pendingIntent ?: header?.pendingIntent ?: baseAction?.pendingIntent
        return LiveItem(
            key = "smartspace:$smartspaceTargetId",
            title = title,
            text = text,
            detail = detail,
            critical = null,
            chronometerBase = NO_CHRONOMETER,
            countDown = false,
            progress = NO_PROGRESS,
            icon = icon?.let(::smartspaceIcon),
            iconTint = iconItem?.shouldTint() ?: true,
            versus = versus,
            pendingIntent = pendingIntent,
            intent =
                if (pendingIntent == null) tap?.intent ?: header?.intent ?: baseAction?.intent
                else null,
            feature = featureType,
        )
    }

    /**
     * Where a smartspace card leads without Google's trampoline: the calendar's schedule at
     * this moment, Google's weather, or a Google search for the card.
     */
    private fun directIntent(feature: Int, query: String?): Intent? =
        when (feature) {
            SmartspaceTarget.FEATURE_CALENDAR,
            SmartspaceTarget.FEATURE_TIME_TO_LEAVE ->
                Intent(
                    Intent.ACTION_VIEW,
                    ContentUris.appendId(
                            CalendarContract.CONTENT_URI.buildUpon().appendPath("time"),
                            System.currentTimeMillis(),
                        )
                        .build(),
                )
            SmartspaceTarget.FEATURE_WEATHER,
            SmartspaceTarget.FEATURE_WEATHER_ALERT,
            SmartspaceTarget.FEATURE_SEVERE_WEATHER_ALERT -> weatherIntent()
            else ->
                query?.let {
                    Intent(Intent.ACTION_WEB_SEARCH)
                        .setPackage(GOOGLE_APP)
                        .putExtra(SearchManager.QUERY, it)
                }
        }

    /**
     * The calendar event a smartspace card shows: the next instance (not yet over, starting
     * within [CALENDAR_LOOKAHEAD]) titled [title]. Smartspace gives no event id, so it is found
     * by title. Null without the calendar permission or a match.
     */
    private fun calendarEventIntent(title: String?): Intent? {
        if (title == null) return null
        if (
            mContext.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "No calendar permission: opening the schedule, not the event")
            return null
        }
        val now = System.currentTimeMillis()
        val uri =
            CalendarContract.Instances.CONTENT_URI.buildUpon()
                .let { ContentUris.appendId(it, now - CALENDAR_LOOKBEHIND) }
                .let { ContentUris.appendId(it, now + CALENDAR_LOOKAHEAD) }
                .build()
        return try {
            mContext.contentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                    ),
                    "${CalendarContract.Instances.TITLE} = ? AND " +
                        "${CalendarContract.Instances.END} > ?",
                    arrayOf(title, now.toString()),
                    "${CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    Intent(
                            Intent.ACTION_VIEW,
                            ContentUris.withAppendedId(
                                CalendarContract.Events.CONTENT_URI,
                                cursor.getLong(0),
                            ),
                        )
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, cursor.getLong(1))
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, cursor.getLong(2))
                        .takeIf(::resolves)
                }
        } catch (e: Exception) {
            Log.w(TAG, "Calendar lookup failed", e)
            null
        }
    }

    /** Pixel Weather if installed, else Google's weather page. */
    private fun weatherIntent(): Intent =
        mContext.packageManager.getLaunchIntentForPackage(PIXEL_WEATHER)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(GOOGLE_WEATHER_URL)).setPackage(GOOGLE_APP)

    /**
     * Google's smartspace taps go through its trampoline, which opens nothing unless the Pixel
     * Launcher is installed as a system app (Google's own check, before anything else).
     */
    private fun isDeadTrampoline(intent: Intent?): Boolean {
        if (intent?.component?.className != SMARTSPACE_TRAMPOLINE) return false
        return try {
            val launcher =
                mContext.packageManager.getPackageInfo(
                    PIXEL_LAUNCHER,
                    PackageManager.GET_PERMISSIONS,
                )
            val system =
                (launcher.applicationInfo?.flags ?: 0) and
                    (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            !system || launcher.permissions.orEmpty().none { it.name == PIXEL_LAUNCHER_QSB }
        } catch (e: PackageManager.NameNotFoundException) {
            true
        }
    }

    private fun resolves(intent: Intent): Boolean =
        mContext.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null

    private fun appIcon(packageName: String): Bitmap? =
        appIcons.getOrPut(packageName) {
            try {
                mContext.packageManager
                    .getApplicationIcon(packageName)
                    .toBitmap(iconSize, iconSize)
            } catch (e: Exception) {
                Log.w(TAG, "No icon for $packageName", e)
                null
            }
        }

    private fun smartspaceIcon(icon: Icon): Bitmap? =
        smartspaceIcons.getOrPut(icon) {
            try {
                icon.loadDrawable(mContext)?.let { drawable ->
                    val w = drawable.intrinsicWidth
                    val h = drawable.intrinsicHeight
                    // A bitmap (smartspace sends small ones, e.g. 63px for calendar) is kept at
                    // its own size: the tile scales it once, smoothly, as it draws.
                    if (drawable is android.graphics.drawable.BitmapDrawable && w > 0 && h > 0) {
                        drawable.bitmap
                    } else if (w > 0 && h > 0) {
                        val scale = iconSize.toFloat() / maxOf(w, h)
                        drawable.toBitmap(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1),
                        )
                    } else {
                        drawable.toBitmap(iconSize, iconSize)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Smartspace icon failed to load", e)
                null
            }
        }

    /** The connected audio device to show, the active one first. */
    private fun connectedAudioDevice(): CachedBluetoothDevice? {
        if (!bluetoothController.isBluetoothEnabled) return null
        val audio =
            bluetoothController.connectedDevices.filter {
                it.isConnectedA2dpDevice ||
                    it.isConnectedLeAudioDevice ||
                    it.isConnectedHfpDevice ||
                    it.isConnectedHearingAidDevice
            }
        return audio.firstOrNull {
            it.isActiveDevice(BluetoothProfile.A2DP) ||
                it.isActiveDevice(BluetoothProfile.LE_AUDIO) ||
                it.isActiveDevice(BluetoothProfile.HEADSET) ||
                it.isActiveDevice(BluetoothProfile.HEARING_AID)
        } ?: audio.firstOrNull()
    }

    /** Follows [device]'s battery: its attribute callback and its Fast Pair metadata. */
    private fun trackBuds(device: CachedBluetoothDevice?) {
        if (device == budsDevice) return
        dropBuds()
        if (device == null) return
        device.registerCallback(backgroundExecutor, budsCallback)
        budsDevice = device
        try {
            bluetoothController.addOnMetadataChangedListener(
                device,
                backgroundExecutor,
                budsMetadataListener,
            )
            budsMetadataRegistered = true
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Battery metadata listener already registered", e)
        }
    }

    private fun dropBuds() {
        val device = budsDevice ?: return
        device.unregisterCallback(budsCallback)
        if (budsMetadataRegistered) {
            try {
                bluetoothController.removeOnMetadataChangedListener(device, budsMetadataListener)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Battery metadata listener already unregistered", e)
            }
        }
        budsMetadataRegistered = false
        budsDevice = null
    }

    private fun formatAlarmTime(time: Long): String {
        val skeleton = if (DateFormat.is24HourFormat(mContext, userTracker.userId)) "Hm" else "hm"
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
        return DateFormat.format(pattern, time).toString()
    }

    private fun formatAlarmDay(time: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = time }
        val days =
            (then.get(Calendar.YEAR) - now.get(Calendar.YEAR)) * 366 +
                then.get(Calendar.DAY_OF_YEAR) - now.get(Calendar.DAY_OF_YEAR)
        return when (days) {
            0 -> mContext.getString(R.string.smart_tile_today)
            1 -> mContext.getString(R.string.smart_tile_tomorrow)
            else -> DateUtils.formatDateTime(mContext, time, DateUtils.FORMAT_SHOW_WEEKDAY)
        }
    }

    override fun handleClick(expandable: Expandable?) {
        val card = shownCard
        mUiHandler.post { open(card, expandable, null) }
    }

    /** A tap on [card] in the tile, on the main thread. */
    fun click(card: Card, expandable: Expandable?, view: View) {
        if (falsingManager.isFalseTap(FalsingManager.LOW_PENALTY)) return
        open(card, expandable, view)
    }

    private fun open(card: Card, expandable: Expandable?, view: View?) {
        val animation =
            expandable?.activityTransitionController(
                InteractionJankMonitor.CUJ_SHADE_APP_LAUNCH_FROM_QS_TILE
            )
        when (card) {
            Card.Buds -> {
                val address = budsAddress
                val intent =
                    if (address != null) {
                        Intent(ACTION_BLUETOOTH_DEVICE_DETAILS)
                            .setPackage(SETTINGS_PACKAGE)
                            .putExtra(
                                EXTRA_SHOW_FRAGMENT_ARGUMENTS,
                                Bundle().apply { putString(KEY_BLUETOOTH_ADDRESS, address) },
                            )
                    } else {
                        Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    }
                mActivityStarter.postStartActivityDismissingKeyguard(intent, 0, animation)
            }
            Card.Weather -> {
                // The lockscreen's own weather action (Google's trampoline), unless that can't
                // work here: then the weather app directly.
                val direct = weatherIntent()
                if (isDeadTrampoline(smartspaceWeatherIntent()) && resolves(direct)) {
                    mActivityStarter.postStartActivityDismissingKeyguard(direct, 0, animation)
                } else {
                    weather?.touchAction?.invoke(view ?: View(mContext))
                }
            }
            Card.Alarm -> {
                val pendingIntent = nextAlarm?.showIntent
                if (pendingIntent != null) {
                    mActivityStarter.postStartActivityDismissingKeyguard(pendingIntent, animation)
                } else {
                    mActivityStarter.postStartActivityDismissingKeyguard(
                        Intent(AlarmClock.ACTION_SHOW_ALARMS),
                        0,
                        animation,
                    )
                }
            }
            Card.Battery ->
                mActivityStarter.postStartActivityDismissingKeyguard(
                    Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
                    0,
                    animation,
                )
            is Card.Live -> {
                val item = live.firstOrNull { it.key == card.key } ?: return
                val pendingIntent = item.pendingIntent
                if (
                    pendingIntent == null &&
                        item.feature in CALENDAR_FEATURES &&
                        isDeadTrampoline(item.intent)
                ) {
                    // The event itself, looked up off the main thread; else the schedule now.
                    mHandler.post {
                        val event = calendarEventIntent(item.title)
                        val target =
                            event ?: directIntent(item.feature, item.title ?: item.text)
                        if (target != null) {
                            mActivityStarter.postStartActivityDismissingKeyguard(
                                target,
                                0,
                                animation,
                            )
                        }
                    }
                    return
                }
                val intent =
                    directIntent(item.feature, item.title ?: item.text)
                        ?.takeIf { isDeadTrampoline(item.intent) && resolves(it) }
                        ?: item.intent
                when {
                    pendingIntent != null ->
                        mActivityStarter.postStartActivityDismissingKeyguard(
                            pendingIntent,
                            animation,
                        )
                    intent != null ->
                        mActivityStarter.postStartActivityDismissingKeyguard(intent, 0, animation)
                }
            }
        }
    }

    override fun getLongClickIntent(): Intent? = null

    override fun getTileLabel(): CharSequence = mContext.getString(R.string.smart_tile_label)

    override fun getMetricsCategory(): Int = 0

    /** The data of every card; a card without data ([budsName], [weatherTemperature] or
     * [alarmTime] null) is left out of the tile. */
    class SmartState : QSTile.State() {
        @JvmField var budsName: String? = null
        @JvmField var budsLeft = -1
        @JvmField var budsRight = -1
        @JvmField var budsCase = -1
        @JvmField var budsOverall = -1
        @JvmField var weatherTemperature: Int? = null
        @JvmField var weatherCelsius = false
        @JvmField var weatherDescription: String? = null
        @JvmField var weatherIcon = 0
        /** Google's weather icon from smartspace, in its own colours, if it sent one. */
        @JvmField var weatherImage: Bitmap? = null
        @JvmField var alarmTime: String? = null
        @JvmField var alarmDay: String? = null
        @JvmField var batteryLevel = -1
        @JvmField var batteryCharging = false
        @JvmField var batteryPluggedIn = false
        @JvmField var batterySaver = false
        @JvmField var batteryEstimate: String? = null
        @JvmField var live: List<LiveItem> = emptyList()

        val cards: List<Card>
            get() = buildList {
                // Live activities first: they matter now.
                for (item in live) add(Card.Live(item.key))
                if (budsName != null) add(Card.Buds)
                if (weatherTemperature != null) add(Card.Weather)
                if (alarmTime != null) add(Card.Alarm)
                add(Card.Battery)
            }

        fun summary(res: android.content.res.Resources): String =
            when {
                budsName != null && budsOverall >= 0 -> "$budsName · $budsOverall%"
                budsName != null -> budsName!!
                batteryLevel >= 0 -> res.getString(R.string.smart_tile_battery_summary, batteryLevel)
                else -> ""
            }

        override fun copyTo(other: QSTile.State): Boolean {
            val o = other as SmartState
            val changed =
                super.copyTo(other) ||
                    o.budsName != budsName ||
                    o.budsLeft != budsLeft ||
                    o.budsRight != budsRight ||
                    o.budsCase != budsCase ||
                    o.budsOverall != budsOverall ||
                    o.weatherTemperature != weatherTemperature ||
                    o.weatherCelsius != weatherCelsius ||
                    o.weatherDescription != weatherDescription ||
                    o.weatherIcon != weatherIcon ||
                    o.weatherImage !== weatherImage ||
                    o.alarmTime != alarmTime ||
                    o.alarmDay != alarmDay ||
                    o.batteryLevel != batteryLevel ||
                    o.batteryCharging != batteryCharging ||
                    o.batteryPluggedIn != batteryPluggedIn ||
                    o.batterySaver != batterySaver ||
                    o.batteryEstimate != batteryEstimate ||
                    o.live != live
            o.budsName = budsName
            o.budsLeft = budsLeft
            o.budsRight = budsRight
            o.budsCase = budsCase
            o.budsOverall = budsOverall
            o.weatherTemperature = weatherTemperature
            o.weatherCelsius = weatherCelsius
            o.weatherDescription = weatherDescription
            o.weatherIcon = weatherIcon
            o.weatherImage = weatherImage
            o.alarmTime = alarmTime
            o.alarmDay = alarmDay
            o.batteryLevel = batteryLevel
            o.batteryCharging = batteryCharging
            o.batteryPluggedIn = batteryPluggedIn
            o.batterySaver = batterySaver
            o.batteryEstimate = batteryEstimate
            o.live = live
            return changed
        }

        override fun toStringBuilder(): StringBuilder {
            val sb = super.toStringBuilder()
            sb.insert(
                sb.length - 1,
                ",buds=$budsName[$budsLeft/$budsRight/$budsCase/$budsOverall]" +
                    ",weather=$weatherTemperature/$weatherIcon,alarm=$alarmDay $alarmTime" +
                    ",battery=$batteryLevel/$batteryCharging/$batteryEstimate" +
                    ",live=${live.map { it.key }}",
            )
            return sb
        }

        override fun copy(): QSTile.State = SmartState().also { copyTo(it) }
    }

    companion object {
        private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        private const val PIXEL_WEATHER = "com.google.android.apps.weather"
        private const val GOOGLE_WEATHER_URL = "https://www.google.com/gaweather"
        private const val SMARTSPACE_TRAMPOLINE =
            "com.google.android.apps.search.assistant.verticals.ambient.smartspace." +
                "trampolineactivity.ExportedSmartspaceTrampolineActivity"
        private const val PIXEL_LAUNCHER = "com.google.android.apps.nexuslauncher"
        private const val PIXEL_LAUNCHER_QSB = "com.google.android.apps.nexuslauncher.permission.QSB"
        const val TILE_SPEC = "smart"

        /** The 2x2 tile's spec, for the grid. */
        @JvmField val SPEC: TileSpec = TileSpec.create(TILE_SPEC)

        const val NO_PROGRESS = -1f
        const val INDETERMINATE = -2f
        const val NO_CHRONOMETER = -1L
        const val NO_FEATURE = -1
        private val CALENDAR_FEATURES =
            setOf(SmartspaceTarget.FEATURE_CALENDAR, SmartspaceTarget.FEATURE_TIME_TO_LEAVE)
        // Instances overlapping [now - behind, now + ahead]; an event already on still counts.
        private const val CALENDAR_LOOKBEHIND = DateUtils.DAY_IN_MILLIS
        private const val CALENDAR_LOOKAHEAD = 2 * DateUtils.DAY_IN_MILLIS

        /**
         * Smartspace features shown as live cards: what's happening now or next (calendar: the
         * next event, with when it starts, as on the lockscreen), not reminders or tips.
         */
        private val LIVE_FEATURES =
            setOf(
                SmartspaceTarget.FEATURE_CALENDAR,
                SmartspaceTarget.FEATURE_FLIGHT,
                SmartspaceTarget.FEATURE_SPORTS,
                SmartspaceTarget.FEATURE_ETA_MONITORING,
                SmartspaceTarget.FEATURE_PACKAGE_TRACKING,
                SmartspaceTarget.FEATURE_TIME_TO_LEAVE,
                SmartspaceTarget.FEATURE_WEATHER_ALERT,
                SmartspaceTarget.FEATURE_SEVERE_WEATHER_ALERT,
                SmartspaceTarget.FEATURE_EARTHQUAKE_ALERT,
                SmartspaceTarget.FEATURE_EARTHQUAKE_OCCURRED,
                SmartspaceTarget.FEATURE_DOORBELL,
                SmartspaceTarget.FEATURE_SAFETY_CHECK,
            )

        private const val ACTION_BLUETOOTH_DEVICE_DETAILS =
            "com.android.settings.BLUETOOTH_DEVICE_DETAIL_SETTINGS"
        private const val SETTINGS_PACKAGE = "com.android.settings"
        private const val EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":settings:show_fragment_args"
        private const val KEY_BLUETOOTH_ADDRESS = "device_address"

        private fun Int?.known(): Int =
            if (this == null || this <= BluetoothDevice.BATTERY_LEVEL_UNKNOWN) -1 else this
    }
}

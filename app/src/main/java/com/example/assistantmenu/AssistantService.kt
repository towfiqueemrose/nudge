package com.example.assistantmenu

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Path
import android.app.NotificationManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat

/** System-level bridge: draws the overlay and performs the global actions. */
class AssistantService : AccessibilityService() {

    private var controller: AssistantOverlayController? = null
    private val prefs: Prefs by lazy { Prefs(this) }
    private var magnifierEnabled = false
    private val mainHandler by lazy { android.os.Handler(mainLooper) }
    private val stateHandler by lazy { android.os.Handler(mainLooper) }
    @Volatile private var soundModeRequest: Int = -1
    private val displayManager by lazy { getSystemService(DisplayManager::class.java) }
    @Volatile private var lastDisplayW = -1
    @Volatile private var lastDisplayH = -1
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val metrics = resources.displayMetrics
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            if (w == lastDisplayW && h == lastDisplayH) return
            lastDisplayW = w
            lastDisplayH = h
            Log.i(TAG, "display changed ${w}x${h}")
            mainHandler.post {
                controller?.refreshSettings()
                controller?.refreshTileStates()
            }
        }
    }
    private val stateRefresh = object : Runnable {
        override fun run() {
            controller?.refreshTileStates()
            stateHandler.postDelayed(this, 1500L)
        }
    }
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in REFRESH_KEYS) {
            Log.i(TAG, "prefs changed: $key")
            mainHandler.post { refreshOverlay() }
        }
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "refresh broadcast received")
            refreshOverlay()
        }
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_VOLUME_CHANGED) {
                val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                if (stream != AudioManager.STREAM_RING && stream != AudioManager.STREAM_NOTIFICATION) return
            }
            val mode = currentSoundMode(this@AssistantService)
            // Ignore broadcasts caused by our own in-flight request; they can report
            // an intermediate DND/ringer state before the mode settles.
            if (soundModeRequest < 0 && prefs.soundMode != mode) {
                prefs.soundMode = mode
                Log.i(TAG, "external sound mode changed -> $mode action=${intent.action}")
            }
            controller?.refreshTileStates()
        }
    }

    private lateinit var rotationObserver: ContentObserver

    override fun onCreate() {
        super.onCreate()
        rotationObserver = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                controller?.refreshTileStates()
            }
        }
        ContextCompat.registerReceiver(
            this,
            refreshReceiver,
            IntentFilter(ACTION_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this,
            ringerReceiver,
            IntentFilter().apply {
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(ACTION_VOLUME_CHANGED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        runCatching {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                rotationObserver,
            )
        }
        runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
        prefs.registerListener(prefListener)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "onServiceConnected")
        val m = resources.displayMetrics
        lastDisplayW = m.widthPixels
        lastDisplayH = m.heightPixels
        isConnected = true
        refreshOverlay()
        stateHandler.removeCallbacks(stateRefresh)
        stateHandler.post(stateRefresh)
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.refreshSettings()
        controller?.refreshTileStates()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(refreshReceiver) }
        runCatching { unregisterReceiver(ringerReceiver) }
        if (::rotationObserver.isInitialized) runCatching { contentResolver.unregisterContentObserver(rotationObserver) }
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        stateHandler.removeCallbacks(stateRefresh)
        prefs.unregisterListener(prefListener)
        isConnected = false
        controller?.hide()
        controller = null
        super.onDestroy()
    }

    private fun refreshOverlay() {
        Log.i(TAG, "refreshOverlay enabled=${prefs.enabled}")
        controller?.hide()
        controller = null
        if (!prefs.enabled) return
        controller = AssistantOverlayController(
            context = this,
            windowManager = getSystemService(WindowManager::class.java),
            prefs = prefs,
            onAction = ::handleAction,
            onBrightnessChange = ::setBrightness,
            onVolumeChange = ::setVolume,
            onRingerMode = ::setRingerMode,
        ).also { it.show() }
    }

    private fun handleAction(action: MenuAction) {
        Log.i(TAG, "action: ${action.key}")
        when (action.key) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            // Volume opens its own popup from the overlay.
            "volume" -> Unit
            "ringer" -> cycleRingerMode()
            // The overlay turns this into the brightness slider popup.
            "brightness" -> Unit
            "rotation" -> { toggleRotation(); mainHandler.postDelayed({ controller?.refreshTileStates() }, 300L) }
            "screenshot" -> {
                if (Build.VERSION.SDK_INT >= 34) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                } else {
                    toast("Screenshot needs Android 14 or newer")
                }
            }
            "power" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                } else {
                    toast("Power menu needs Android 9 or newer")
                }
            }
            "lock" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                } else {
                    toast("Lock needs Android 9 or newer")
                }
            }
            "magnifier" -> toggleMagnifier()
            "settings" -> startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun setVolume(value: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val target = value.coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        val result = runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        Log.i(
            TAG,
            "volume write $value->$target result=${result.isSuccess} " +
                "actual=${audio.getStreamVolume(AudioManager.STREAM_MUSIC)} error=${result.exceptionOrNull()}",
        )
    }

    private fun toggleMagnifier() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            toast("Magnifier needs Android 7.0 or newer")
            return
        }
        val controller = magnificationController ?: run {
            toast("Magnifier is not available")
            return
        }
        val currentScale = runCatching { controller.scale }.getOrDefault(1.0f)
        val enable = currentScale <= 1.05f && !magnifierEnabled
        magnifierEnabled = enable
        val scale = if (enable) 2.0f else 1.0f
        val centerX = resources.displayMetrics.widthPixels / 2f
        val centerY = resources.displayMetrics.heightPixels / 2f
        val ok = runCatching {
            if (scale > 1.0f) {
                controller.setCenter(centerX, centerY, false)
                controller.setScale(scale, true)
            } else {
                controller.setScale(1.0f, true)
            }
            true
        }.getOrDefault(false)
        Log.i(TAG, "magnifier scale=$scale ok=$ok current=$currentScale")
        if (!ok) toast("Could not toggle magnifier")
    }

    private fun cycleRingerMode() {
        val current = currentSoundMode(this)
        val next = when (current) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        Log.i(TAG, "sound cycle current=$current -> $next")
        setRingerMode(next)
    }

    private val soundModeSettle = Runnable {
        val mode = soundModeRequest
        if (mode < 0) return@Runnable
        val actual = currentSoundMode(this)
        if (actual != mode) {
            Log.i(TAG, "sound mode bounce detected req=$mode actual=$actual; reapplying")
            runCatching { applyRingerMode(mode) }
        }
        soundModeRequest = -1
        prefs.soundMode = currentSoundMode(this)
        controller?.refreshTileStates()
    }

    private fun applyRingerMode(mode: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val notifications = getSystemService(NotificationManager::class.java)
        val ringMax = audio.getStreamMaxVolume(AudioManager.STREAM_RING)
        val notifMax = audio.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)
        val ringNow = audio.getStreamVolume(AudioManager.STREAM_RING)
        val notifNow = audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION)

        // Keep the last audible levels so General can restore them after Mute/Vibrate.
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            if (ringNow > 0) prefs.savedRingVolume = ringNow
            if (notifNow > 0) prefs.savedNotificationVolume = notifNow
        }

        when (mode) {
            AudioManager.RINGER_MODE_SILENT -> {
                // Silent/Mute requires Notification policy (DND) access on Android 8+.
                runCatching { notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE) }
                runCatching { audio.ringerMode = AudioManager.RINGER_MODE_SILENT }
            }
            AudioManager.RINGER_MODE_VIBRATE -> {
                if (notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                    runCatching { notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
                }
                runCatching { audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
            }
            else -> { // NORMAL
                if (notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                    runCatching { notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
                }
                runCatching { audio.ringerMode = AudioManager.RINGER_MODE_NORMAL }
                val restoreRing = (prefs.savedRingVolume.takeIf { it > 0 } ?: ringNow).coerceIn(1, ringMax.coerceAtLeast(1))
                val restoreNotif = (prefs.savedNotificationVolume.takeIf { it > 0 } ?: notifNow).coerceIn(1, notifMax.coerceAtLeast(1))
                runCatching { audio.setStreamVolume(AudioManager.STREAM_RING, restoreRing, 0) }
                runCatching { audio.setStreamVolume(AudioManager.STREAM_NOTIFICATION, restoreNotif, 0) }
            }
        }
    }

    private fun setRingerMode(mode: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val notifications = getSystemService(NotificationManager::class.java)
        val dndGranted = runCatching { notifications.isNotificationPolicyAccessGranted }.getOrDefault(false)

        if (!dndGranted) {
            // Without Do Not Disturb access Android blocks RINGER_MODE_SILENT with a
            // SecurityException, and zeroing streams only bounces the phone into
            // VIBRATE. Ask for access instead of faking Mute and trapping the cycle.
            if (mode == AudioManager.RINGER_MODE_SILENT) {
                Log.i(TAG, "sound mode needs DND access for Mute")
                requestDndAccess()
                return
            }
            if (notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                // DND is on from another source; without policy access we cannot clear it.
                toast("Allow Do Not Disturb access to change sound modes")
                requestDndAccess()
                return
            }
        }

        soundModeRequest = mode
        mainHandler.removeCallbacks(soundModeSettle)
        val result = runCatching { applyRingerMode(mode) }

        // Some devices process DND/filter changes asynchronously and bounce the ringer
        // mode back. Re-apply once after broadcasts settle so a second tap isn't needed.
        mainHandler.postDelayed(soundModeSettle, 350L)

        if (result.isSuccess) {
            prefs.soundMode = currentSoundMode(this)
            Log.i(
                TAG,
                "sound mode set req=$mode pref=${prefs.soundMode} actual=${audio.ringerMode} ring=${audio.getStreamVolume(AudioManager.STREAM_RING)}/${audio.getStreamMaxVolume(AudioManager.STREAM_RING)} notif=${audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION)}/${audio.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)} filter=${runCatching { notifications.currentInterruptionFilter }.getOrDefault(-1)} dnd=$dndGranted",
            )
        } else {
            val err = result.exceptionOrNull()
            Log.w(TAG, "sound mode FAILED req=$mode actual=${audio.ringerMode} err=$err")
            toast("Sound mode failed: ${err?.javaClass?.simpleName ?: "unknown"}")
        }
        controller?.refreshTileStates()
    }

    private fun requestDndAccess() {
        toast("Allow Do Not Disturb access to use Mute")
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(MainActivity.EXTRA_OPEN_DND_SETTINGS, true),
        )
    }

    private fun setBrightness(value: Int) {
        if (!canWriteSystemSettings()) {
            toast("Grant 'Modify system settings' first")
            return
        }
        // Auto brightness ignores a manual value, so switch to manual first.
        runCatching {
            Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, value.coerceIn(1, 255))
        }
    }

    private fun toggleRotation() {
        if (!canWriteSystemSettings()) {
            requestWriteSettings("auto-rotate")
            return
        }
        val current = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
        val next = if (current == 1) 0 else 1
        Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, next)
        toast("Auto-rotate ${if (next == 1) "on" else "off"}")
    }

    private fun canWriteSystemSettings(): Boolean = Settings.System.canWrite(this)

    private fun requestWriteSettings(feature: String) {
        toast("Grant 'Modify system settings' to use $feature")
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(MainActivity.EXTRA_OPEN_WRITE_SETTINGS, true),
        )
    }

    private fun clickAt(x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            toast("Pointer needs Android 7 or newer")
            return
        }
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.1f, y + 0.1f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "AssistantMenu"
        const val ACTION_REFRESH = "com.example.assistantmenu.REFRESH"
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private val REFRESH_KEYS = setOf("enabled", "selected_keys", "tile_order", "opacity", "button_size_dp", "popup_size", "menu_theme", "icon_color", "button_style", "edge_side", "edge_y")

        /** True while the system has this accessibility service bound. */
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}

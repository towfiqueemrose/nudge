package com.example.assistantmenu

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.app.NotificationManager
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat

/** System-level bridge: draws the overlay and performs the global actions. */
class AssistantService : AccessibilityService() {

    private var controller: AssistantOverlayController? = null
    private val prefs: Prefs by lazy { Prefs(this) }
    private var magnifierEnabled = false
    private val mainHandler by lazy { android.os.Handler(mainLooper) }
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

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            refreshReceiver,
            IntentFilter(ACTION_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        prefs.registerListener(prefListener)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "onServiceConnected")
        isConnected = true
        refreshOverlay()
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        runCatching { unregisterReceiver(refreshReceiver) }
        prefs.unregisterListener(prefListener)
        isConnected = false
        controller?.hide()
        controller = null
        super.onDestroy()
    }

    private fun refreshOverlay() {
        Log.i(TAG, "refreshOverlay enabled=${prefs.enabled}")
        if (!prefs.enabled) {
            controller?.hide()
            controller = null
            return
        }
        val existing = controller
        if (existing != null) {
            existing.refreshSettings()
            return
        }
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
            // Volume and sound mode open their own popups from the overlay.
            "volume", "ringer" -> Unit
            // The overlay turns this into the brightness slider popup.
            "brightness" -> Unit
            "rotation" -> toggleRotation()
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

    private fun setRingerMode(mode: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val notifications = getSystemService(NotificationManager::class.java)
        if (
            (mode == AudioManager.RINGER_MODE_SILENT || mode == AudioManager.RINGER_MODE_NORMAL) &&
            !notifications.isNotificationPolicyAccessGranted
        ) {
            Log.i(TAG, "requesting DND access for sound mode")
            toast("Grant Do Not Disturb / Modes access for sound mode")
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    )
                    .putExtra(MainActivity.EXTRA_OPEN_DND_SETTINGS, true),
            )
            return
        }
        // Mute engages Do Not Disturb, so General has to clear it before restoring sound.
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            runCatching {
                notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
        }
        val result = runCatching { audio.ringerMode = mode }
        Log.i(
            TAG,
            "ringer write $mode result=${result.isSuccess} actual=${audio.ringerMode} error=${result.exceptionOrNull()}",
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
        private val REFRESH_KEYS = setOf("enabled", "selected_keys", "tile_order", "opacity", "button_size_dp")

        /** True while the system has this accessibility service bound. */
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}

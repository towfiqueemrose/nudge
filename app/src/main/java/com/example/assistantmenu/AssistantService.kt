package com.example.assistantmenu

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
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

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshOverlay()
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            refreshReceiver,
            IntentFilter(ACTION_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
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
            onPointerTap = ::clickAt,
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
            "volume_up" -> adjustVolume(AudioManager.ADJUST_RAISE)
            "volume_down" -> adjustVolume(AudioManager.ADJUST_LOWER)
            "brightness" -> toggleBrightness()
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
            "pointer" -> controller?.setPointerEnabled(!prefs.pointerEnabled)
            "accessibility" -> startActivity(
                Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun adjustVolume(direction: Int) {
        val audio = getSystemService(AudioManager::class.java)
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toggleBrightness() {
        if (!canWriteSystemSettings()) {
            requestWriteSettings("brightness")
            return
        }
        // Auto brightness ignores a manual value, so switch to manual first.
        runCatching {
            Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
        }
        val current = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 120)
        val next = if (current < 120) 200 else 60
        runCatching {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
        }
        toast("Brightness set to $next")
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
            Intent(this, SettingsActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(SettingsActivity.EXTRA_OPEN_WRITE_SETTINGS, true),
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

        /** True while the system has this accessibility service bound. */
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}

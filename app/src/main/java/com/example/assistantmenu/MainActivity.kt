package com.example.assistantmenu

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Single home screen: permissions, menu tiles and floating-button settings all live here.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private var pendingPermission: String? = null
    private var guidedSetup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = "NUDGE"
        prefs = Prefs(this)
        pendingPermission = savedInstanceState?.getString(STATE_PENDING_PERMISSION)
        guidedSetup = savedInstanceState?.getBoolean(STATE_GUIDED_SETUP) ?: false

        findViewById<Button>(R.id.btnSetup).setOnClickListener { startGuidedSetup() }
        handlePermissionIntents()

        findViewById<Switch>(R.id.switchEnabled).apply {
            isChecked = prefs.enabled
            setOnCheckedChangeListener { _, checked ->
                prefs.enabled = checked
                sendRefresh()
            }
        }

        renderItems()

        val opacityValue = findViewById<TextView>(R.id.opacityValue)
        val sizeValue = findViewById<TextView>(R.id.sizeValue)
        findViewById<SeekBar>(R.id.seekOpacity).apply {
            max = Prefs.MAX_OPACITY - Prefs.MIN_OPACITY
            progress = prefs.opacity - Prefs.MIN_OPACITY
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                prefs.opacity = Prefs.MIN_OPACITY + progress
                opacityValue.text = "${prefs.opacity}%"
                sendRefresh()
            })
        }
        opacityValue.text = "${prefs.opacity}%"

        findViewById<SeekBar>(R.id.seekSize).apply {
            max = Prefs.MAX_SIZE_DP - Prefs.MIN_SIZE_DP
            progress = prefs.buttonSizeDp - Prefs.MIN_SIZE_DP
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                prefs.buttonSizeDp = Prefs.MIN_SIZE_DP + progress
                sizeValue.text = "${prefs.buttonSizeDp} dp"
                sendRefresh()
            })
        }
        sizeValue.text = "${prefs.buttonSizeDp} dp"

        findViewById<Button>(R.id.btnReset).setOnClickListener {
            prefs.resetButtonSettings()
            renderItems()
            findViewById<SeekBar>(R.id.seekOpacity).progress = prefs.opacity - Prefs.MIN_OPACITY
            findViewById<SeekBar>(R.id.seekSize).progress = prefs.buttonSizeDp - Prefs.MIN_SIZE_DP
            findViewById<TextView>(R.id.opacityValue).text = "${prefs.opacity}%"
            findViewById<TextView>(R.id.sizeValue).text = "${prefs.buttonSizeDp} dp"
            sendRefresh()
            toast("Button settings reset")
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun renderItems() {
        findViewById<LinearLayout>(R.id.itemsContainer).removeAllViews()
        prefs.tileOrder.mapNotNull { MenuAction.fromKey(it) }.forEach { action ->
            findViewById<LinearLayout>(R.id.itemsContainer).addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(CheckBox(this@MainActivity).apply {
                    text = action.label
                    isChecked = prefs.isSelected(action.key)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnCheckedChangeListener { _, checked ->
                        prefs.setSelected(action.key, checked)
                        sendRefresh()
                    }
                })
                addView(Button(this@MainActivity).apply {
                    text = "▲"
                    layoutParams = LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT)
                    setOnClickListener { prefs.moveTile(action.key, -1); renderItems(); sendRefresh() }
                })
                addView(Button(this@MainActivity).apply {
                    text = "▼"
                    layoutParams = LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT)
                    setOnClickListener { prefs.moveTile(action.key, 1); renderItems(); sendRefresh() }
                })
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun simpleSeekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePermissionIntents()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_PERMISSION, pendingPermission)
        outState.putBoolean(STATE_GUIDED_SETUP, guidedSetup)
    }

    override fun onResume() {
        super.onResume()
        renderPermissionStatus()
        continueGuidedSetupIfPossible()
        // Opening the app is enough to bring the overlay back if the service is bound.
        if (isServiceEnabled() && AssistantService.isConnected) sendRefresh()
    }

    private fun handlePermissionIntents() {
        when {
            intent.getBooleanExtra(EXTRA_START_SETUP, false) -> {
                intent.removeExtra(EXTRA_START_SETUP)
                startGuidedSetup()
            }
            intent.getBooleanExtra(EXTRA_OPEN_WRITE_SETTINGS, false) -> {
                intent.removeExtra(EXTRA_OPEN_WRITE_SETTINGS)
                guidedSetup = false
                pendingPermission = PERMISSION_WRITE_SETTINGS
                openWriteSettings()
            }
            intent.getBooleanExtra(EXTRA_OPEN_DND_SETTINGS, false) -> {
                intent.removeExtra(EXTRA_OPEN_DND_SETTINGS)
                guidedSetup = false
                pendingPermission = PERMISSION_DND
                openDndSettings()
            }
        }
    }

    private fun startGuidedSetup() {
        guidedSetup = true
        if (!openNextMissingPermission(guided = true)) {
            guidedSetup = false
            toast("All permissions are already granted")
        }
    }

    private fun continueGuidedSetupIfPossible() {
        val pending = pendingPermission ?: return
        if (!isPermissionGranted(pending)) {
            // User came back without granting it; stop auto-advancing to avoid a loop.
            pendingPermission = null
            guidedSetup = false
            renderPermissionStatus()
            return
        }
        pendingPermission = null
        if (guidedSetup) {
            val openedNext = openNextMissingPermission(guided = true)
            if (!openedNext) {
                guidedSetup = false
                toast("Setup complete")
                renderPermissionStatus()
            }
        } else {
            renderPermissionStatus()
        }
    }

    private fun openNextMissingPermission(guided: Boolean): Boolean {
        val next = nextMissingPermission() ?: return false
        guidedSetup = guided
        pendingPermission = next
        when (next) {
            PERMISSION_ACCESSIBILITY -> openAccessibilitySettings()
            PERMISSION_WRITE_SETTINGS -> openWriteSettings()
            PERMISSION_DND -> openDndSettings()
        }
        return true
    }

    private fun nextMissingPermission(): String? = when {
        !isAccessibilityGranted() -> PERMISSION_ACCESSIBILITY
        !Settings.System.canWrite(this) -> PERMISSION_WRITE_SETTINGS
        !getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted -> PERMISSION_DND
        else -> null
    }

    private fun isPermissionGranted(key: String): Boolean = when (key) {
        PERMISSION_ACCESSIBILITY -> isAccessibilityGranted()
        PERMISSION_WRITE_SETTINGS -> Settings.System.canWrite(this)
        PERMISSION_DND -> getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        else -> false
    }

    private fun renderPermissionStatus() {
        val accessibilityGranted = isAccessibilityGranted()
        val writeGranted = Settings.System.canWrite(this)
        val dndGranted = getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

        val missing = mutableListOf<String>()
        if (!accessibilityGranted) missing += "Accessibility (required for the floating menu and button actions)"
        if (!writeGranted) missing += "Modify system settings (optional, for Brightness and Auto-rotate)"
        if (!dndGranted) missing += "Do Not Disturb access (optional, for Sound mode)"

        val setupButton = findViewById<Button>(R.id.btnSetup)
        val needed = findViewById<TextView>(R.id.permissionsNeeded)
        if (missing.isEmpty()) {
            setupButton.visibility = View.GONE
            needed.visibility = View.GONE
        } else {
            setupButton.visibility = View.VISIBLE
            setupButton.text = "Allow permissions"
            needed.visibility = View.VISIBLE
            needed.text = "Permissions needed:\n" + missing.joinToString("\n") { "• $it" }
        }
    }

    private fun isAccessibilityGranted(): Boolean {
        val enabledBySettings = isAssistantServiceEnabled(this)
        val manager = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledService = manager
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
        return enabledBySettings || enabledService || AssistantService.isConnected
    }

    private fun openAccessibilitySettings() {
        val component = ComponentName(this, AssistantService::class.java).flattenToString()
        val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").apply {
            putExtra(Intent.EXTRA_COMPONENT_NAME, component)
        }
        val opened = runCatching { startActivity(details) }.isSuccess
        if (!opened) {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { toast("Could not open Accessibility settings") }
        }
    }

    private fun openWriteSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
            )
        }.onFailure { toast("Could not open Modify system settings") }
    }

    private fun openDndSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }.onFailure { toast("Could not open Do Not Disturb access") }
    }

    private fun sendRefresh() {
        sendBroadcast(Intent(AssistantService.ACTION_REFRESH).setPackage(packageName))
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun isServiceEnabled(): Boolean = isAssistantServiceEnabled(this)

    companion object {
        const val EXTRA_OPEN_WRITE_SETTINGS = "open_write_settings"
        const val EXTRA_OPEN_DND_SETTINGS = "open_dnd_settings"
        const val EXTRA_START_SETUP = "start_setup"
        private const val STATE_PENDING_PERMISSION = "pending_permission"
        private const val STATE_GUIDED_SETUP = "guided_setup"
        private const val PERMISSION_ACCESSIBILITY = "accessibility"
        private const val PERMISSION_WRITE_SETTINGS = "write_settings"
        private const val PERMISSION_DND = "dnd"
    }
}

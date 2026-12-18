package com.example.assistantmenu

import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** In-app configuration screen that mirrors the real Assistant menu settings. */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        title = "Assistant menu"
        prefs = Prefs(this)

        findViewById<TextView>(R.id.statusText).text = if (isServiceEnabled()) {
            "Status: accessibility service is ON"
        } else {
            "Status: service is OFF — enable it in Accessibility settings"
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { toast("Could not open Accessibility settings") }
        }

        findViewById<Button>(R.id.btnWriteSettings).setOnClickListener { openWriteSettings() }
        findViewById<Button>(R.id.btnDndAccess).setOnClickListener { openDndSettings() }
        handlePermissionIntents()

        findViewById<Switch>(R.id.switchEnabled).apply {
            isChecked = prefs.enabled
            setOnCheckedChangeListener { _, checked ->
                prefs.enabled = checked
                sendRefresh()
            }
        }

        findViewById<LinearLayout>(R.id.itemsContainer).apply {
            removeAllViews()
            MenuAction.entries.forEach { action ->
                addView(
                    CheckBox(this@SettingsActivity).apply {
                        text = action.label
                        isChecked = prefs.isSelected(action.key)
                        setOnCheckedChangeListener { _, checked ->
                            prefs.setSelected(action.key, checked)
                            sendRefresh()
                        }
                    },
                )
            }
        }

        findViewById<SeekBar>(R.id.seekOpacity).apply {
            max = Prefs.MAX_OPACITY - Prefs.MIN_OPACITY
            progress = prefs.opacity - Prefs.MIN_OPACITY
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                prefs.opacity = Prefs.MIN_OPACITY + progress
                findViewById<TextView>(R.id.opacityValue).text = "${prefs.opacity}%"
                sendRefresh()
            })
        }
        findViewById<TextView>(R.id.opacityValue).text = "${prefs.opacity}%"

        findViewById<SeekBar>(R.id.seekSize).apply {
            max = Prefs.MAX_SIZE_DP - Prefs.MIN_SIZE_DP
            progress = prefs.buttonSizeDp - Prefs.MIN_SIZE_DP
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                prefs.buttonSizeDp = Prefs.MIN_SIZE_DP + progress
                findViewById<TextView>(R.id.sizeValue).text = "${prefs.buttonSizeDp} dp"
                sendRefresh()
            })
        }
        findViewById<TextView>(R.id.sizeValue).text = "${prefs.buttonSizeDp} dp"

        findViewById<Button>(R.id.btnReset).setOnClickListener {
            prefs.resetPosition()
            sendRefresh()
            toast("Button position reset")
        }
    }

    private fun simpleSeekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
    }

    private fun isServiceEnabled(): Boolean = isAssistantServiceEnabled(this)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePermissionIntents()
    }

    private fun handlePermissionIntents() {
        if (intent.getBooleanExtra(EXTRA_OPEN_WRITE_SETTINGS, false)) {
            intent.removeExtra(EXTRA_OPEN_WRITE_SETTINGS)
            openWriteSettings()
        } else if (intent.getBooleanExtra(EXTRA_OPEN_DND_SETTINGS, false)) {
            intent.removeExtra(EXTRA_OPEN_DND_SETTINGS)
            openDndSettings()
        }
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.writeSettingsStatus).text = if (Settings.System.canWrite(this)) {
            "Status: granted — brightness and rotation tiles will work"
        } else {
            "Status: not granted — tap the button above"
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        findViewById<TextView>(R.id.dndStatus).text = if (notificationManager.isNotificationPolicyAccessGranted) {
            "Status: granted — Mute mode will work"
        } else {
            "Status: not granted — tap the button above"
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

    companion object {
        const val EXTRA_OPEN_WRITE_SETTINGS = "open_write_settings"
        const val EXTRA_OPEN_DND_SETTINGS = "open_dnd_settings"
    }
}

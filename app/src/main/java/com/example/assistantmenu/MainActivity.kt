package com.example.assistantmenu

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Launcher screen: explains the one manual step and links to the settings screen. */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = "Assistant menu"

        findViewById<TextView>(R.id.launcherStatus).text = if (isServiceEnabled()) {
            "Accessibility service is enabled. The floating button should be visible over other apps."
        } else {
            "Step 1: enable 'Assistant menu' under Settings → Accessibility → Accessibility services.\n" +
                "Step 2: come back here and open the settings to customise the menu."
        }

        findViewById<Button>(R.id.btnOpenSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.btnRestore).setOnClickListener { restoreButton() }
        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
    }

    override fun onResume() {
        super.onResume()
        // Opening the app is enough to bring the overlay back if the service is bound.
        if (isServiceEnabled() && AssistantService.isConnected) sendRefresh()
    }

    private fun restoreButton() {
        if (!isServiceEnabled()) {
            toast("Enable 'Assistant menu' in the next screen")
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            return
        }
        if (!AssistantService.isConnected) {
            toast("Accessibility service is not running - toggle it off and on in the next screen")
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            return
        }
        Prefs(this).enabled = true
        sendRefresh()
        toast("Floating button restored")
    }

    private fun sendRefresh() {
        sendBroadcast(Intent(AssistantService.ACTION_REFRESH).setPackage(packageName))
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun isServiceEnabled(): Boolean = isAssistantServiceEnabled(this)
}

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
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Single home screen: permissions, menu tiles and floating-button settings all live here.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private var pendingPermission: String?
        get() = prefs.pendingPermissionKey.takeIf { it.isNotEmpty() }
        set(value) { prefs.pendingPermissionKey = value.orEmpty() }
    private var guidedSetup: Boolean
        get() = prefs.guidedSetupActive
        set(value) { prefs.guidedSetupActive = value }

    // RadioGroup/Switch restore their checked state after onCreate and fire
    // change listeners for it. Ignore those synthetic events so restoring or
    // recreating this activity cannot write prefs and trigger another recreate.
    private var suppressUiCallbacks = false

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        suppressUiCallbacks = true
        try {
            super.onRestoreInstanceState(savedInstanceState)
        } finally {
            suppressUiCallbacks = false
        }
    }

    private fun withSuppressedUiCallbacks(block: () -> Unit) {
        val previous = suppressUiCallbacks
        suppressUiCallbacks = true
        try {
            block()
        } finally {
            suppressUiCallbacks = previous
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        val desiredNightMode =
            if (prefs.menuTheme == Prefs.THEME_LIGHT) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        if (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode() != desiredNightMode) {
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(desiredNightMode)
        }
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = "NUDGE"

        findViewById<Button>(R.id.btnSetup).setOnClickListener { startGuidedSetup() }
        handlePermissionIntents()

        findViewById<Switch>(R.id.switchEnabled).apply {
            isChecked = prefs.enabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressUiCallbacks) return@setOnCheckedChangeListener
                prefs.enabled = checked
                sendRefresh()
            }
        }

        renderItems()

        val opacityValue = findViewById<TextView>(R.id.opacityValue)
        val sizeValue = findViewById<TextView>(R.id.sizeValue)
        val popupSizeValue = findViewById<TextView>(R.id.popupSizeValue)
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

        findViewById<SeekBar>(R.id.seekPopupSize).apply {
            max = Prefs.MAX_POPUP_SIZE - Prefs.MIN_POPUP_SIZE
            progress = prefs.popupSizePercent - Prefs.MIN_POPUP_SIZE
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                prefs.popupSizePercent = Prefs.MIN_POPUP_SIZE + progress
                popupSizeValue.text = "${prefs.popupSizePercent}%"
                sendRefresh()
            })
        }
        popupSizeValue.text = "${prefs.popupSizePercent}%"



        val groupMenuTheme = findViewById<RadioGroup>(R.id.groupMenuTheme)
        withSuppressedUiCallbacks {
            groupMenuTheme.check(if (prefs.menuTheme == Prefs.THEME_LIGHT) R.id.radioThemeLight else R.id.radioThemeDark)
        }
        groupMenuTheme.setOnCheckedChangeListener { _, checkedId ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            prefs.menuTheme = if (checkedId == R.id.radioThemeLight) Prefs.THEME_LIGHT else Prefs.THEME_DARK
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                if (prefs.menuTheme == Prefs.THEME_LIGHT) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            )
            sendRefresh()
        }
        renderIconColorChoices()

        val edgeSideRow = findViewById<View>(R.id.edgeSideRow)
        val groupStyle = findViewById<RadioGroup>(R.id.groupStyle)
        val groupSide = findViewById<RadioGroup>(R.id.groupEdgeSide)
        fun syncStyleUi() {
            val edge = prefs.buttonStyle == Prefs.STYLE_EDGE
            withSuppressedUiCallbacks {
                groupStyle.check(if (edge) R.id.radioEdge else R.id.radioFloating)
                edgeSideRow.visibility = if (edge) View.VISIBLE else View.GONE
                groupSide.check(if (prefs.edgeSide == Prefs.EDGE_LEFT) R.id.radioEdgeLeft else R.id.radioEdgeRight)
            }
        }
        syncStyleUi()
        groupStyle.setOnCheckedChangeListener { _, checkedId ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            prefs.buttonStyle = if (checkedId == R.id.radioEdge) Prefs.STYLE_EDGE else Prefs.STYLE_FLOATING
            edgeSideRow.visibility = if (prefs.buttonStyle == Prefs.STYLE_EDGE) View.VISIBLE else View.GONE
            sendRefresh()
        }
        groupSide.setOnCheckedChangeListener { _, checkedId ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            prefs.edgeSide = if (checkedId == R.id.radioEdgeLeft) Prefs.EDGE_LEFT else Prefs.EDGE_RIGHT
            sendRefresh()
        }

        findViewById<Button>(R.id.btnReset).setOnClickListener {
            withSuppressedUiCallbacks {
                prefs.resetButtonSettings()
                findViewById<SeekBar>(R.id.seekOpacity).progress = prefs.opacity - Prefs.MIN_OPACITY
                findViewById<SeekBar>(R.id.seekSize).progress = prefs.buttonSizeDp - Prefs.MIN_SIZE_DP
                findViewById<SeekBar>(R.id.seekPopupSize).progress = prefs.popupSizePercent - Prefs.MIN_POPUP_SIZE
                findViewById<TextView>(R.id.opacityValue).text = "${prefs.opacity}%"
                findViewById<TextView>(R.id.sizeValue).text = "${prefs.buttonSizeDp} dp"
                findViewById<TextView>(R.id.popupSizeValue).text = "${prefs.popupSizePercent}%"
                findViewById<RadioGroup>(R.id.groupMenuTheme).check(if (prefs.menuTheme == Prefs.THEME_LIGHT) R.id.radioThemeLight else R.id.radioThemeDark)
                renderIconColorChoices()
                renderItems()
                syncStyleUi()
            }
            sendRefresh()
            toast("Button settings reset")
        }
    }

    private fun renderIconColorChoices() {
        val selected = prefs.iconColor
        val dark = prefs.menuTheme != Prefs.THEME_LIGHT
        listOf(
            R.id.colorBlue to Prefs.ICON_BLUE,
            R.id.colorWhite to Prefs.ICON_WHITE,
            R.id.colorBlack to Prefs.ICON_BLACK,
            R.id.colorGreen to Prefs.ICON_GREEN,
            R.id.colorOrange to Prefs.ICON_ORANGE,
            R.id.colorPurple to Prefs.ICON_PURPLE,
        ).forEach { (id, key) ->
            val v = findViewById<View>(id)
            val isSel = key == selected
            val color = when (key) {
                Prefs.ICON_WHITE -> 0xFFFFFFFF.toInt()
                Prefs.ICON_BLACK -> 0xFF1A1F2B.toInt()
                Prefs.ICON_GREEN -> 0xFF34A853.toInt()
                Prefs.ICON_ORANGE -> 0xFFF28B30.toInt()
                Prefs.ICON_PURPLE -> 0xFFA56DFF.toInt()
                else -> 0xFF2F6BFF.toInt()
            }
            val strokeColor = when {
                !isSel && dark -> 0x55FFFFFF
                !isSel -> 0x33000000
                key == Prefs.ICON_BLUE -> 0xFFFFFFFF.toInt()
                key == Prefs.ICON_WHITE -> 0xFF2F6BFF.toInt()
                dark -> 0xFFFFFFFF.toInt()
                else -> 0xFF1A1F2B.toInt()
            }
            val strokeWidth = if (isSel) dp(3) else dp(1)
            v.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(color)
                setStroke(strokeWidth, strokeColor)
            }
            val size = dp(if (isSel) 38 else 34)
            (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.width = size
                lp.height = size
                v.layoutParams = lp
            }
            v.alpha = if (isSel) 1f else 0.85f
            v.isClickable = true
            v.isFocusable = true
            v.setOnClickListener {
                prefs.iconColor = key
                renderIconColorChoices()
                renderItems()
                sendRefresh()
            }
        }
    }

    private fun previewIconColor(): Int = when (prefs.iconColor) {
        Prefs.ICON_WHITE -> 0xFFFFFFFF.toInt()
        Prefs.ICON_BLACK -> 0xFF1A1F2B.toInt()
        Prefs.ICON_GREEN -> 0xFF34A853.toInt()
        Prefs.ICON_ORANGE -> 0xFFF28B30.toInt()
        Prefs.ICON_PURPLE -> 0xFFA56DFF.toInt()
        else -> 0xFF2F6BFF.toInt()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun renderItems() {
        val container = findViewById<LinearLayout>(R.id.itemsContainer)
        container.removeAllViews()
        val dark = prefs.menuTheme != Prefs.THEME_LIGHT
        val selectedBg = if (dark) 0xFF2A3140.toInt() else 0xFFF7F9FF.toInt()
        val unselectedBg = if (dark) 0xFF23262D.toInt() else 0xFFF2F4F7.toInt()
        val selectedStroke = if (dark) 0xFF4A6A9A.toInt() else 0xFFBFD2FF.toInt()
        val unselectedStroke = if (dark) 0xFF3A3F48.toInt() else 0xFFE3E7EF.toInt()
        val textColor = if (dark) 0xFFF1F3F6.toInt() else 0xFF1A1F2B.toInt()
        val mutedColor = if (dark) 0xFFA5ADB8.toInt() else 0xFF7A8494.toInt()

        val selected = prefs.selectedKeys
        val ordered = prefs.tileOrder.mapNotNull { MenuAction.fromKey(it) }
        val actions = ordered.filter { it.key in selected } + ordered.filter { it.key !in selected }

        actions.chunked(3).forEach { rowItems ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER
            }
            rowItems.forEach { action ->
                val isSelected = action.key in selected
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER
                    tag = action.key
                    setPadding(dp(6), dp(10), dp(6), dp(8))
                    alpha = if (isSelected) 1f else 0.45f
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        cornerRadius = dp(14).toFloat()
                        setColor(if (isSelected) selectedBg else unselectedBg)
                        setStroke(dp(1), if (isSelected) selectedStroke else unselectedStroke)
                    }
                    isClickable = true
                    isLongClickable = true
                }

                val icon = android.widget.ImageView(this).apply {
                    setImageResource(action.iconRes)
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        if (isSelected) previewIconColor() else mutedColor
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                }
                val label = TextView(this).apply {
                    text = action.label
                    textSize = 11f
                    gravity = android.view.Gravity.CENTER
                    maxLines = 2
                    setTextColor(if (isSelected) textColor else mutedColor)
                }

                tile.addView(icon)
                tile.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                })

                tile.setOnClickListener {
                    val willSelect = action.key !in prefs.selectedKeys
                    prefs.setSelected(action.key, willSelect)
                    if (!willSelect) {
                        val list = prefs.tileOrder.toMutableList()
                        if (list.remove(action.key)) {
                            list.add(action.key)
                            prefs.tileOrder = list
                        }
                    }
                    renderItems()
                    sendRefresh()
                }
                tile.setOnLongClickListener {
                    it.startDragAndDrop(
                        android.content.ClipData.newPlainText("tile", action.key),
                        View.DragShadowBuilder(it),
                        it,
                        0,
                    )
                    it.alpha = 0.35f
                    true
                }
                tile.setOnDragListener { v, event ->
                    val source = event.localState as? View
                    when (event.action) {
                        android.view.DragEvent.ACTION_DRAG_STARTED -> true
                        android.view.DragEvent.ACTION_DRAG_ENTERED -> {
                            if (source != null && source !== v) v.setBackgroundColor(if (dark) 0x334A7DFF.toInt() else 0x1A2F6BFF)
                            true
                        }
                        android.view.DragEvent.ACTION_DRAG_EXITED -> {
                            v.background = android.graphics.drawable.GradientDrawable().apply {
                                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                                cornerRadius = dp(14).toFloat()
                                val sel = (v.tag as? String) in prefs.selectedKeys
                                setColor(if (sel) selectedBg else unselectedBg)
                                setStroke(dp(1), if (sel) selectedStroke else unselectedStroke)
                            }
                            true
                        }
                        android.view.DragEvent.ACTION_DROP -> {
                            val fromKey = event.clipData?.getItemAt(0)?.text?.toString()
                            val toKey = v.tag as? String
                            if (source != null && fromKey != null && toKey != null && fromKey != toKey) {
                                reorderTile(fromKey, toKey)
                            } else {
                                renderItems()
                            }
                            true
                        }
                        android.view.DragEvent.ACTION_DRAG_ENDED -> {
                            source?.alpha = 1f
                            if (!event.result) renderItems()
                            true
                        }
                        else -> true
                    }
                }

                val lp = LinearLayout.LayoutParams(0, dp(84), 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                }
                row.addView(tile, lp)
            }
            repeat(3 - rowItems.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(84), 1f).apply {
                    marginStart = dp(4); marginEnd = dp(4); topMargin = dp(4); bottomMargin = dp(4)
                })
            }
            container.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun reorderTile(fromKey: String, toKey: String) {
        val selected = prefs.selectedKeys
        val ordered = prefs.tileOrder.mapNotNull { MenuAction.fromKey(it) }
        val list = (ordered.filter { it.key in selected } + ordered.filter { it.key !in selected })
            .map { it.key }.toMutableList()
        val from = list.indexOf(fromKey)
        val to = list.indexOf(toKey)
        if (from < 0 || to < 0 || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        prefs.tileOrder = list
        renderItems()
        sendRefresh()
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
            PERMISSION_DND -> openDndSettings()
            PERMISSION_WRITE_SETTINGS -> openWriteSettings()
        }
        return true
    }

    private fun nextMissingPermission(): String? = when {
        !isAccessibilityGranted() -> PERMISSION_ACCESSIBILITY
        !Settings.System.canWrite(this) -> PERMISSION_WRITE_SETTINGS
        !isPermissionGranted(PERMISSION_DND) -> PERMISSION_DND
        else -> null
    }

    private fun isPermissionGranted(key: String): Boolean = when (key) {
        PERMISSION_ACCESSIBILITY -> isAccessibilityGranted()
        PERMISSION_DND -> getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        PERMISSION_WRITE_SETTINGS -> Settings.System.canWrite(this)
        else -> false
    }

    private fun renderPermissionStatus() {
        val accessibilityGranted = isAccessibilityGranted()
        val writeGranted = Settings.System.canWrite(this)

        val dndGranted = isPermissionGranted(PERMISSION_DND)
        val missing = mutableListOf<String>()
        if (!accessibilityGranted) missing += "Accessibility (required for the floating menu and button actions)"
        if (!writeGranted) missing += "Modify system settings (optional, for Brightness and Auto-rotate)"
        if (!dndGranted) missing += "Do Not Disturb access (needed for Mute sound mode)"

        val setupButton = findViewById<Button>(R.id.btnSetup)
        val needed = findViewById<TextView>(R.id.permissionsNeeded)
        val missingRequired = !accessibilityGranted
        setupButton.visibility = if (missing.isNotEmpty()) View.VISIBLE else View.GONE
        setupButton.text = "Allow permissions"
        needed.visibility = if (missing.isNotEmpty()) View.VISIBLE else View.GONE
        needed.text = if (missing.isEmpty()) "" else "Permissions needed:\n" + missing.joinToString("\n") { "• $it" }

        // Gate main UI until required Accessibility permission is granted.
        findViewById<View>(R.id.mainContent).visibility = if (missingRequired) View.GONE else View.VISIBLE
        findViewById<View>(R.id.permissionCard).visibility = if (missing.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private var permissionDialog: AlertDialog? = null

    private fun maybeShowPermissionPopup() {
        if (!isAccessibilityGranted()) {
            if (pendingPermission != null) return
            if (permissionDialog?.isShowing == true) return
            permissionDialog = AlertDialog.Builder(this)
                .setTitle("Permission required")
                .setMessage("NUDGE needs Accessibility permission to show the floating menu and button actions. Tap Allow to enable it.")
                .setCancelable(false)
                .setPositiveButton("Allow") { _, _ ->
                    pendingPermission = PERMISSION_ACCESSIBILITY
                    guidedSetup = false
                    openAccessibilitySettings()
                }
                .show()
            return
        }
        permissionDialog?.dismiss()
        permissionDialog = null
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
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { toast("Could not open Modify system settings") }
    }

    private fun openDndSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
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
        private const val PERMISSION_ACCESSIBILITY = "accessibility"
        private const val PERMISSION_DND = "dnd"
        private const val PERMISSION_WRITE_SETTINGS = "write_settings"
    }
}

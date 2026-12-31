package com.example.assistantmenu

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.provider.Settings
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.max
import kotlin.math.abs

private const val TAG = "AssistantMenu"
private const val PAGE_SIZE = 9
private const val TILE_W_DP = 66
private const val TILE_H_DP = 66
private const val PANEL_PAD_DP = 6
private const val NAV_H_DP = 28
private const val NAV_BTN_W_DP = 40
private const val NAV_LABEL_W_DP = 54

/**
 * Draws the floating button and the tiled menu panel from the accessibility service.
 */
class AssistantOverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val prefs: Prefs,
    private val onAction: (MenuAction) -> Unit,
    private val onBrightnessChange: (Int) -> Unit,
    private val onVolumeChange: (Int) -> Unit,
    private val onRingerMode: (Int) -> Unit,
) {
    private val audio: AudioManager = context.getSystemService(AudioManager::class.java)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun isDarkTheme(): Boolean = prefs.menuTheme != Prefs.THEME_LIGHT
    private val textColor get() = if (isDarkTheme()) Color.WHITE else Color.parseColor("#1A1A1A")
    private val accentColor get() = when (prefs.iconColor) {
        Prefs.ICON_WHITE -> Color.WHITE
        Prefs.ICON_BLACK -> Color.parseColor("#1A1A1A")
        Prefs.ICON_GREEN -> Color.parseColor("#34A853")
        Prefs.ICON_ORANGE -> Color.parseColor("#F28B30")
        Prefs.ICON_PURPLE -> Color.parseColor("#A56DFF")
        else -> if (isDarkTheme()) Color.parseColor("#8AB4F8") else Color.parseColor("#0B57D0")
    }
    private val iconTintColor get() = accentColor

    private fun themedBgColor(): Int {
        val alpha = (prefs.opacity.coerceIn(Prefs.MIN_OPACITY, Prefs.MAX_OPACITY) * 255 / 100)
        val base = if (isDarkTheme()) 0x22 else 0xFF
        return Color.argb(alpha, base, base, base)
    }
    private fun popupStrokeColor(): Int = if (isDarkTheme()) Color.parseColor("#55FFFFFF") else Color.parseColor("#22000000")

    private val buttonSizePx: Int get() = dp(prefs.buttonSizeDp)
    private val edgeWidthPx: Int get() = dp(22)
    private val edgeHeightPx: Int get() = dp(64)
    // Wider touch target for the edge handle.
    private val edgeTouchWidthPx: Int get() = dp(32)

    private lateinit var brightnessSeek: SeekBar
    private lateinit var brightnessValue: TextView
    private lateinit var volumeSeek: SeekBar
    private lateinit var volumeValue: TextView
    private lateinit var ringerCurrent: TextView
    private val tileViews = mutableListOf<View>()
    private val tileIcons = mutableMapOf<String, ImageView>()
    private val tileLabels = mutableMapOf<String, TextView>()
    private val buttonView: View = createButton()
    private val edgeView: View = createEdgeButton()
    private val panelCard: LinearLayout = createCard()
    private val brightnessCard: LinearLayout = createBrightnessCard()
    private val volumeCard: LinearLayout = createVolumeCard()
    private val ringerCard: LinearLayout = createRingerCard()
    private val panelRoot: FrameLayout = createPanelRoot()

    private val buttonParams = overlayParams(
        buttonSizePx,
        buttonSizePx,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    )
    private val panelParams = overlayParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    )

    private var panelShown = false
    private var panelAdded = false
    private var added = false
    private var panelPage = 0

    private fun isEdge(): Boolean = prefs.buttonStyle == Prefs.STYLE_EDGE
    private fun useEdgeHandle(): Boolean = isEdge()
    private fun currentHandle(): View = if (useEdgeHandle()) edgeView else buttonView

    private fun setHandleVisible(visible: Boolean) {
        val view = currentHandle()
        view.visibility = if (visible) View.VISIBLE else View.GONE
        view.alpha = if (visible) 1f else 0f
        if (useEdgeHandle()) applyEdgeBackground()
        Log.i(TAG, "handle visible=$visible style=${prefs.buttonStyle}")
    }

    fun show() {
        if (added) return
        added = true
        applyHandleLayout()
        val view = currentHandle()
        safeAdd(view, buttonParams)
        setHandleVisible(true)
        Log.i(TAG, "overlay shown style=${prefs.buttonStyle} effectiveEdge=${useEdgeHandle()} landscape=${isLandscape()} side=${prefs.edgeSide} pos=${buttonParams.x},${buttonParams.y} size=${buttonParams.width}x${buttonParams.height}")
        view.post {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            Log.i(TAG, "button screen=${loc[0]},${loc[1]} ${view.width}x${view.height}")
        }
    }

    fun hide() {
        if (!added) return
        added = false
        hidePanel()
        safeRemove(buttonView)
        safeRemove(edgeView)
    }

    fun refreshSettings() {
        if (!added) return
        // If effective handle style changed (or orientation forced floating), swap the handle view.
        if (useEdgeHandle() && buttonView.parent != null) {
            safeRemove(buttonView)
            applyHandleLayout()
            safeAdd(edgeView, buttonParams)
        } else if (!useEdgeHandle() && edgeView.parent != null) {
            safeRemove(edgeView)
            applyHandleLayout()
            safeAdd(buttonView, buttonParams)
        } else {
            applyHandleLayout()
            val view = currentHandle()
            runCatching { windowManager.updateViewLayout(view, buttonParams) }
        }
        applyPopupStyle()
        rebuildPanel()
        setHandleVisible(true)
        if (panelShown) showCard(panelCard, "panel")
        val view = currentHandle()
        Log.i(TAG, "overlay refreshed style=${prefs.buttonStyle} effectiveEdge=${useEdgeHandle()} landscape=${isLandscape()} size=${buttonParams.width}x${buttonParams.height} alpha=${view.alpha}")
        view.post {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            Log.i(TAG, "button screen=${loc[0]},${loc[1]} ${view.width}x${view.height}")
        }
    }

    private fun applyPopupStyle() {
        listOf(panelCard, brightnessCard, volumeCard, ringerCard).forEach { card ->
            (card.background as? GradientDrawable)?.let { bg ->
                bg.setColor(themedBgColor())
                bg.setStroke(dp(1), popupStrokeColor())
            } ?: run {
                card.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(if (card === panelCard) 16 else 16).toFloat()
                    setColor(themedBgColor())
                    setStroke(dp(1), popupStrokeColor())
                }
            }
        }
    }

    private fun rebuildPanel() {
        panelCard.removeAllViews()
        tileViews.clear()
        tileIcons.clear()
        tileLabels.clear()
        panelCard.setPadding(pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP))
        panelCard.layoutParams = panelCardLayoutParams()
        val items = prefs.orderedSelectedActions()
        val pages = max(1, (items.size + PAGE_SIZE - 1) / PAGE_SIZE)
        panelPage = panelPage.coerceIn(0, pages - 1)
        Log.i(TAG, "panel tiles=${items.size} pages=$pages page=${panelPage + 1}: ${items.joinToString { it.shortLabel }}")

        // Always reserve all 3 x 3 slots so the popup never shrinks, even with one tile.
        val pageItems = items.drop(panelPage * PAGE_SIZE).take(PAGE_SIZE)
        var row: LinearLayout? = null
        for (index in 0 until PAGE_SIZE) {
            if (index % 3 == 0) {
                row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                panelCard.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            val action = pageItems.getOrNull(index)
            val slot = if (action != null) {
                createTile(action)
            } else {
                View(context).apply { visibility = View.INVISIBLE }
            }
            row!!.addView(slot, LinearLayout.LayoutParams(pdp(TILE_W_DP), pdp(TILE_H_DP)))
        }


    }

    private fun switchPanelPage(delta: Int) {
        val count = prefs.orderedSelectedActions().size
        val pages = max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE)
        val next = (panelPage + delta).coerceIn(0, pages - 1)
        if (next == panelPage) return
        panelPage = next
        rebuildPanel()
        refreshTileStates()
        Log.i(TAG, "panel page changed to ${panelPage + 1}/$pages")
        if (panelShown) showCard(panelCard, "panel")
    }

    private fun createButton(): View = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
        }
        alpha = 1f
        contentDescription = "Assistant menu"
        addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_accessibility)
                imageTintList = ColorStateList.valueOf(iconTintColor)
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            },
        )
        setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0f
            private var startY = 0f
            private var originX = 0
            private var originY = 0
            private var moved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        val (ox, oy) = windowOrigin()
                        originX = buttonParams.x + ox
                        originY = buttonParams.y + oy
                        moved = false
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startX).toInt()
                        val dy = (event.rawY - startY).toInt()
                        if (abs(dx) + abs(dy) > 6) moved = true
                        val (screenW, screenH) = screenSize()
                        val (ox, oy) = windowOrigin()
                        buttonParams.x = (originX + dx - ox).coerceIn(-ox, screenW - ox - buttonSizePx)
                        buttonParams.y = (originY + dy - oy).coerceIn(-oy, screenH - oy - buttonSizePx)
                        runCatching { windowManager.updateViewLayout(buttonView, buttonParams) }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            val (sw, sh) = screenSize()
                            val (ox, oy) = windowOrigin()
                            prefs.buttonX = buttonParams.x + ox
                            prefs.buttonY = buttonParams.y + oy
                            prefs.buttonScreenW = sw
                            prefs.buttonScreenH = sh
                            hidePanel()
                        } else if (panelShown) {
                            buttonView.postDelayed({ hidePanel() }, 120L)
                        } else {
                            showPanel()
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun applyHandleLayout() {
        val (screenW, screenH) = screenSize()
        val view = currentHandle()
        view.alpha = 1f
        val (originX, originY) = windowOrigin()
        if (useEdgeHandle()) {
            buttonParams.width = edgeTouchWidthPx
            buttonParams.height = edgeHeightPx
            val side = prefs.edgeSide
            val screenX = if (side == Prefs.EDGE_LEFT) 0 else (screenW - edgeTouchWidthPx).coerceAtLeast(0)
            val defaultY = (screenH * 0.4f).toInt()
            val rawY = if (prefs.edgeY >= 0) prefs.edgeY + originY else defaultY
            buttonParams.x = screenX - originX
            buttonParams.y = rawY.coerceIn(originY, (screenH - edgeHeightPx).coerceAtLeast(originY)) - originY
            applyEdgeBackground()
        } else {
            val size = buttonSizePx
            buttonParams.width = size
            buttonParams.height = size
            val (bx, by) = resolvedFloatingPosition(screenW, screenH, size)
            buttonParams.x = bx - originX
            buttonParams.y = by - originY
            buttonView.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
            }
        }
        Log.i(TAG, "handle layout screen=${screenW}x${screenH} origin=${originX},${originY} params=${buttonParams.x},${buttonParams.y} size=${buttonParams.width}x${buttonParams.height}")
    }

    private fun resolvedFloatingPosition(screenW: Int, screenH: Int, size: Int): Pair<Int, Int> {
        val maxX = (screenW - size).coerceAtLeast(0)
        val maxY = (screenH - size).coerceAtLeast(0)
        val edgeFallback = isEdge() && isLandscape()
        val savedX = prefs.buttonX
        val savedY = prefs.buttonY

        // Edge-style in landscape uses floating button as a fallback.
        // Keep it on the configured edge side (not middle). Preserve Y from a
        // same-screen saved position or from edge/floating Y on the other orientation.
        if (edgeFallback) {
            val oldW = prefs.buttonScreenW
            val oldH = prefs.buttonScreenH
            val hasSameScreenSavedPos = savedX in 0..maxX && savedY in 0..maxY && oldW == screenW && oldH == screenH
            val edgeSnap = dp(48)
            val savedOnConfiguredEdge = if (prefs.edgeSide == Prefs.EDGE_LEFT) {
                savedX <= edgeSnap
            } else {
                savedX >= maxX - edgeSnap
            }
            val x = when {
                hasSameScreenSavedPos && savedOnConfiguredEdge -> savedX
                prefs.edgeSide == Prefs.EDGE_LEFT -> 0
                else -> maxX
            }
            var y = when {
                hasSameScreenSavedPos -> savedY
                savedY >= 0 && oldH > 0 && oldH != screenH -> {
                    val oldMaxY = (oldH - size).coerceAtLeast(1)
                    ((savedY.toFloat() / oldMaxY.toFloat()) * maxY).toInt()
                }
                prefs.edgeY >= 0 -> {
                    val oldMaxY = (screenH - edgeHeightPx).coerceAtLeast(1)
                    ((prefs.edgeY.toFloat() / oldMaxY.toFloat()) * maxY).toInt()
                }
                savedY >= 0 -> savedY
                else -> screenH / 3
            }
            y = y.coerceIn(0, maxY)
            if (prefs.buttonX != x || prefs.buttonY != y || prefs.buttonScreenW != screenW || prefs.buttonScreenH != screenH) {
                prefs.buttonX = x
                prefs.buttonY = y
                prefs.buttonScreenW = screenW
                prefs.buttonScreenH = screenH
            }
            Log.i(TAG, "floating pos edge-fallback side=${prefs.edgeSide} screen=${screenW}x${screenH} -> $x,$y (saved=$savedX,$savedY old=${oldW}x${oldH} sameScreen=$hasSameScreenSavedPos onConfiguredEdge=$savedOnConfiguredEdge)")
            return x to y
        }

        if (savedX < 0 || savedY < 0) {
            val defX = (screenW - size - dp(16)).coerceAtLeast(0)
            val defY = screenH / 3
            prefs.buttonX = defX
            prefs.buttonY = defY
            prefs.buttonScreenW = screenW
            prefs.buttonScreenH = screenH
            return defX to defY
        }

        var oldW = prefs.buttonScreenW
        var oldH = prefs.buttonScreenH
        var x = savedX
        var y = savedY
        var remapped = false

        // Fallback for older saved positions with no screen-size metadata.
        if ((oldW <= 0 || oldH <= 0) && (screenW != screenH)) {
            val swappedMaxX = (screenH - size).coerceAtLeast(0)
            val swappedMaxY = (screenW - size).coerceAtLeast(0)
            val fitsCurrent = savedX in 0..maxX && savedY in 0..maxY
            val fitsSwapped = savedX in 0..swappedMaxX && savedY in 0..swappedMaxY
            val edgeSnap = dp(32)
            fun edgeScore(mx: Int, my: Int, sx: Int, sy: Int): Int {
                val cx = sx.coerceIn(0, mx)
                val cy = sy.coerceIn(0, my)
                var score = 0
                if (cx <= edgeSnap) score++
                if (cx >= mx - edgeSnap) score++
                if (cy <= edgeSnap) score++
                if (cy >= my - edgeSnap) score++
                return score
            }
            val currentScore = edgeScore(maxX, maxY, savedX, savedY)
            val swappedScore = edgeScore(swappedMaxX, swappedMaxY, savedX, savedY)
            val shouldSwap = when {
                !fitsCurrent && fitsSwapped -> true
                fitsCurrent && !fitsSwapped -> false
                fitsCurrent && fitsSwapped -> swappedScore > currentScore
                else -> false
            }
            if (shouldSwap) {
                oldW = screenH
                oldH = screenW
            }
            Log.i(TAG, "floating pos infer old=${oldW}x${oldH} fitsCurrent=$fitsCurrent fitsSwapped=$fitsSwapped currentScore=$currentScore swappedScore=$swappedScore shouldSwap=$shouldSwap")
        }

        // When rotating, remap the saved position into the new screen so the
        // button keeps the same relative spot and stays near the same edge.
        if (oldW > 0 && oldH > 0 && (oldW != screenW || oldH != screenH)) {
            val oldMaxX = (oldW - size).coerceAtLeast(1)
            val oldMaxY = (oldH - size).coerceAtLeast(1)
            val relX = savedX.toFloat() / oldMaxX.toFloat()
            val relY = savedY.toFloat() / oldMaxY.toFloat()
            x = (relX * maxX).toInt()
            y = (relY * maxY).toInt()

            val edgeSnap = dp(32)
            if (savedX <= edgeSnap) x = 0
            if (savedX >= oldMaxX - edgeSnap) x = maxX
            if (savedY <= edgeSnap) y = 0
            if (savedY >= oldMaxY - edgeSnap) y = maxY
            remapped = true
        }

        val resolvedX = x.coerceIn(0, maxX)
        val resolvedY = y.coerceIn(0, maxY)

        // Self-heal: persist the resolved position and current screen size.
        if (remapped || prefs.buttonX != resolvedX || prefs.buttonY != resolvedY || prefs.buttonScreenW != screenW || prefs.buttonScreenH != screenH) {
            prefs.buttonX = resolvedX
            prefs.buttonY = resolvedY
            prefs.buttonScreenW = screenW
            prefs.buttonScreenH = screenH
        }

        Log.i(TAG, "floating pos saved=$savedX,$savedY oldScreen=${oldW}x${oldH} screen=${screenW}x${screenH} size=$size -> $resolvedX,$resolvedY remapped=$remapped")
        return resolvedX to resolvedY
    }

    private fun applyEdgeBackground() {
        val radius = dp(12).toFloat()
        val radii = if (prefs.edgeSide == Prefs.EDGE_LEFT) {
            // round on right side
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        } else {
            // round on left side
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        }
        edgeView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(themedBgColor())
            setStroke(dp(1), if (panelShown) accentColor else popupStrokeColor())
        }
    }

    private fun createEdgeButton(): View = FrameLayout(context).apply {
        contentDescription = "Assistant menu"
        // Main logo only (no long strip).
        addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_accessibility)
                imageTintList = ColorStateList.valueOf(iconTintColor)
                alpha = 0.95f
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            },
        )
        setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0f
            private var startY = 0f
            private var originY = 0
            private var startSide = Prefs.EDGE_RIGHT
            private var moved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        originY = buttonParams.y
                        startSide = prefs.edgeSide
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startX).toInt()
                        val dy = (event.rawY - startY).toInt()
                        if (abs(dx) + abs(dy) > dp(6)) moved = true
                        val (screenW, screenH) = screenSize()
                        // vertical drag
                        buttonParams.y = (originY + dy).coerceIn(0, (screenH - edgeHeightPx).coerceAtLeast(0))
                        // snap to opposite side when dragged far horizontally
                        val threshold = screenW / 3
                        val newSide = when {
                            startSide == Prefs.EDGE_RIGHT && (startX - event.rawX) > threshold -> Prefs.EDGE_LEFT
                            startSide == Prefs.EDGE_LEFT && (event.rawX - startX) > threshold -> Prefs.EDGE_RIGHT
                            else -> startSide
                        }
                        if (newSide != prefs.edgeSide) {
                            prefs.edgeSide = newSide
                            applyEdgeBackground()
                        }
                        val (ox, oy) = windowOrigin()
                        buttonParams.x = (if (prefs.edgeSide == Prefs.EDGE_LEFT) 0 else (screenW - edgeTouchWidthPx).coerceAtLeast(0)) - ox
                        buttonParams.y = buttonParams.y.coerceIn(0, (screenH - oy - edgeHeightPx).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(edgeView, buttonParams) }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            prefs.edgeY = buttonParams.y
                            hidePanel()
                        } else if (panelShown) {
                            v.postDelayed({ hidePanel() }, 120L)
                        } else {
                            showPanel()
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun createCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
        }
        elevation = dp(8).toFloat()
        setPadding(pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP), pdp(PANEL_PAD_DP))

        val items = prefs.orderedSelectedActions()
        Log.i(TAG, "panel tiles=${items.size}: ${items.joinToString { it.shortLabel }}")
        var row: LinearLayout? = null
        items.forEachIndexed { index, action ->
            if (index % 3 == 0) {
                row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            row!!.addView(createTile(action), LinearLayout.LayoutParams(dp(TILE_W_DP), dp(TILE_H_DP)))
        }
    }

    private fun createTile(action: MenuAction): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        tag = "tile:${action.key}"
        tileViews.add(this)
        setOnClickListener {
            Log.i(TAG, "tile clicked: ${action.key}")
            when (action.key) {
                "brightness" -> {
                    onAction(action)
                    showBrightnessPopup()
                }
                "volume" -> {
                    onAction(action)
                    showVolumePopup()
                }
                "screenshot" -> {
                    // Hide overlay UI before capture so it doesn't appear in the screenshot.
                    val handle = currentHandle()
                    hidePanel(restoreHandle = false)
                    safeRemove(handle)
                    mainHandler.postDelayed({
                        onAction(action)
                        mainHandler.postDelayed({
                            if (added && handle.parent == null) {
                                safeAdd(handle, buttonParams)
                                setHandleVisible(true)
                            }
                        }, 1500L)
                    }, 500L)
                }
                else -> onAction(action)
            }
            post { refreshTileStates() }
        }
        addView(
            ImageView(context).apply {
                setImageResource(iconFor(action))
                imageTintList = ColorStateList.valueOf(accentColor)
                layoutParams = LinearLayout.LayoutParams(pdp(22), pdp(22)).apply { gravity = Gravity.CENTER }
                tileIcons[action.key] = this
            },
        )
        addView(
            TextView(context).apply {
                text = labelFor(action)
                setTextColor(textColor)
                textSize = 9.5f * popupScale()
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(pdp(TILE_W_DP - 4), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER
                }
                tileLabels[action.key] = this
            },
        )
    }

    private fun createBrightnessCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
        }
        elevation = dp(8).toFloat()
        setPadding(dp(12), dp(12), dp(12), dp(12))

        addView(TextView(context).apply {
            text = "Brightness"
            setTextColor(textColor)
            textSize = 15f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (Settings.System.canWrite(context)) {
            val sliderContainer = FrameLayout(context).apply {
                addView(SeekBar(context).apply {
                    max = 254
                    progress = currentBrightness() - 1
                    rotation = 270f
                    thumbTintList = ColorStateList.valueOf(accentColor)
                    progressTintList = ColorStateList.valueOf(accentColor)
                    progressBackgroundTintList = ColorStateList.valueOf(
                        if (isDarkTheme()) Color.parseColor("#666666") else Color.parseColor("#CCCCCC"),
                    )
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                            brightnessValue.text = "${brightnessPercent(progress + 1)}%"
                            if (fromUser) {
                                val value = progress + 1
                                Log.i(TAG, "brightness set to $value")
                                onBrightnessChange(value)
                            }
                        }

                        override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                        override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                    })
                    brightnessSeek = this
                }, FrameLayout.LayoutParams(dp(180), dp(48), Gravity.CENTER))
            }
            addView(sliderContainer, LinearLayout.LayoutParams(dp(52), dp(180)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
                bottomMargin = dp(6)
            })
        } else {
            addView(TextView(context).apply {
                text = "Grant 'Modify system settings' to use the slider"
                setTextColor(textColor)
                textSize = 12f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
                bottomMargin = dp(12)
            })
            addView(Button(context).apply {
                text = "Grant permission"
                setOnClickListener {
                    runCatching {
                        context.startActivity(
                            Intent(context, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(MainActivity.EXTRA_OPEN_WRITE_SETTINGS, true),
                        )
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        brightnessValue = TextView(context).apply {
            text = "${brightnessPercent(currentBrightness())}%"
            setTextColor(textColor)
            textSize = 13f
            gravity = Gravity.CENTER
        }
        addView(brightnessValue, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
    }

    private fun currentBrightness(): Int =
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 120).coerceIn(1, 255)

    private fun brightnessPercent(value: Int): Int = value * 100 / 255

    private fun createVolumeCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
        }
        elevation = dp(8).toFloat()
        setPadding(dp(12), dp(12), dp(12), dp(12))

        addView(TextView(context).apply {
            text = "Volume"
            setTextColor(textColor)
            textSize = 15f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val container = FrameLayout(context).apply {
            addView(SeekBar(context).apply {
                this.max = max
                progress = currentVolume()
                rotation = 270f
                thumbTintList = ColorStateList.valueOf(accentColor)
                progressTintList = ColorStateList.valueOf(accentColor)
                progressBackgroundTintList = ColorStateList.valueOf(
                    if (isDarkTheme()) Color.parseColor("#666666") else Color.parseColor("#CCCCCC"),
                )
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                        volumeValue.text = "${progress * 100 / max}%"
                        if (fromUser) {
                            Log.i(TAG, "volume set to $progress")
                            onVolumeChange(progress)
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                })
                volumeSeek = this
            }, FrameLayout.LayoutParams(dp(180), dp(48), Gravity.CENTER))
        }
        addView(container, LinearLayout.LayoutParams(dp(52), dp(180)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
            bottomMargin = dp(6)
        })

        volumeValue = TextView(context).apply {
            text = "${currentVolume() * 100 / max}%"
            setTextColor(textColor)
            textSize = 13f
            gravity = Gravity.CENTER
        }
        addView(volumeValue, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
    }

    private fun createRingerCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(themedBgColor())
            setStroke(dp(1), popupStrokeColor())
        }
        elevation = dp(8).toFloat()
        setPadding(dp(14), dp(12), dp(14), dp(12))

        addView(TextView(context).apply {
            text = "Sound mode"
            setTextColor(textColor)
            textSize = 15f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addView(TextView(context).apply {
            text = "Current: ${ringerName()}"
            setTextColor(textColor)
            textSize = 13f
            gravity = Gravity.CENTER
            ringerCurrent = this
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(10)
        })

        listOf(
            "General" to AudioManager.RINGER_MODE_NORMAL,
            "Vibrate" to AudioManager.RINGER_MODE_VIBRATE,
            "Mute" to AudioManager.RINGER_MODE_SILENT,
        ).forEach { (name, mode) ->
            addView(Button(context).apply {
                text = name
                tag = "ringer:$name"
                setOnClickListener {
                    Log.i(TAG, "ringer mode: $name")
                    onRingerMode(mode)
                    ringerCurrent.text = "Current: ${ringerName()}"
                    Log.i(TAG, "sound mode current=${ringerCurrent.text}")
                }
            }, LinearLayout.LayoutParams(dp(130), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(4)
            })
        }
    }

    private fun currentVolume(): Int =
        audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))

    private fun ringerName(): String = when (currentSoundMode(context)) {
        AudioManager.RINGER_MODE_SILENT -> "Mute"
        AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
        else -> "General"
    }

    private fun iconFor(action: MenuAction): Int = when (action.key) {
        "ringer" -> when (currentSoundMode(context)) {
            AudioManager.RINGER_MODE_SILENT -> R.drawable.ic_sound_mute
            AudioManager.RINGER_MODE_VIBRATE -> R.drawable.ic_sound_vibrate
            else -> R.drawable.ic_ringer
        }
        "rotation" -> if (isAutoRotateEnabled()) R.drawable.ic_rotation
            else if (isLandscape()) R.drawable.ic_rotation_landscape
            else R.drawable.ic_rotation_portrait
        else -> action.iconRes
    }

    private fun labelFor(action: MenuAction): String = action.label

    private fun isAutoRotateEnabled(): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1

    private fun isLandscape(): Boolean {
        val (w, h) = screenSize()
        return w > h
    }

    private var lastScreenW = -1
    private var lastScreenH = -1

    fun refreshTileStates() {
        val (sw, sh) = screenSize()
        if (added && (sw != lastScreenW || sh != lastScreenH)) {
            val oldW = lastScreenW
            val oldH = lastScreenH
            lastScreenW = sw
            lastScreenH = sh
            Log.i(TAG, "screen size changed ${oldW}x${oldH} -> ${sw}x${sh}; refreshing layout")
            refreshSettings()
            return
        } else if (lastScreenW < 0) {
            lastScreenW = sw
            lastScreenH = sh
        }
        MenuAction.entries.forEach { action ->
            tileIcons[action.key]?.setImageResource(iconFor(action))
            tileLabels[action.key]?.text = labelFor(action)
        }
        if (::ringerCurrent.isInitialized) ringerCurrent.text = "Current: ${ringerName()}"
        if (panelShown) {
            Log.i(TAG, "tile states ringer=${ringerName()} autoRotate=${isAutoRotateEnabled()} landscape=${isLandscape()}")
        }
    }

    private fun createPanelRoot(): FrameLayout = object : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var hasDown = false
        private var swiped = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    hasDown = true
                    swiped = false
                }
                MotionEvent.ACTION_MOVE -> {
                    // System edge gestures can steal ACTION_DOWN near the screen
                    // edge and deliver only moves once the pointer leaves that zone.
                    if (!hasDown) {
                        downX = event.rawX
                        downY = event.rawY
                        hasDown = true
                    }
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!swiped && abs(dx) > dp(32) && abs(dx) > abs(dy) * 1.4f) {
                        // Left-to-right swipe goes back; right-to-left swipe goes forward.
                        swiped = true
                        switchPanelPage(if (dx > 0) -1 else 1)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hasDown = false
                }
            }
            if (swiped) return true
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        setOnClickListener { postDelayed({ hidePanel() }, 120L) }
        isClickable = true
        addView(panelCard, panelCardLayoutParams())
        listOf(brightnessCard, volumeCard, ringerCard).forEach {
            it.visibility = View.GONE
            addView(it, cardLayoutParams())
        }
    }

    private fun popupScale(): Float = prefs.popupSizePercent / 100f
    private fun pdp(base: Int): Int = (dp(base) * popupScale()).toInt().coerceAtLeast(1)

    // 3 x 3 tiles + card padding. Fixed size across pages; no page info row.
    private fun panelCardLayoutParams() = FrameLayout.LayoutParams(
        pdp(PANEL_PAD_DP * 2 + TILE_W_DP * 3),
        pdp(PANEL_PAD_DP * 2 + TILE_H_DP * 3),
        Gravity.TOP or Gravity.START,
    )

    private fun cardLayoutParams() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.START,
    )

    private fun showPanel() {
        if (!added) return
        panelPage = 0
        rebuildPanel()
        panelCard.visibility = View.VISIBLE
        brightnessCard.visibility = View.GONE
        volumeCard.visibility = View.GONE
        ringerCard.visibility = View.GONE
        refreshTileStates()
        setHandleVisible(true)
        showCard(panelCard, "panel")
        Log.i(TAG, "panel page=${panelPage + 1}")
        panelCard.post {
            tileViews.forEach { tile ->
                val t = IntArray(2)
                tile.getLocationOnScreen(t)
                Log.i(TAG, "tile ${tile.tag} screen=${t[0]},${t[1]} ${tile.width}x${tile.height}")
            }
        }
    }

    private fun showBrightnessPopup() {
        if (!added) return
        panelCard.visibility = View.GONE
        brightnessCard.visibility = View.VISIBLE
        volumeCard.visibility = View.GONE
        ringerCard.visibility = View.GONE
        setHandleVisible(true)
        if (::brightnessSeek.isInitialized) {
            brightnessSeek.progress = currentBrightness() - 1
        }
        brightnessValue.text = "${brightnessPercent(currentBrightness())}%"
        showCard(brightnessCard, "brightness popup")
        brightnessCard.post {
            val loc = IntArray(2)
            brightnessCard.getLocationOnScreen(loc)
            Log.i(TAG, "brightness popup screen=${loc[0]},${loc[1]} ${brightnessCard.width}x${brightnessCard.height}")
            if (::brightnessSeek.isInitialized) {
                val s = IntArray(2)
                brightnessSeek.getLocationOnScreen(s)
                Log.i(TAG, "brightness slider screen=${s[0]},${s[1]} ${brightnessSeek.width}x${brightnessSeek.height}")
                val rect = android.graphics.Rect()
                brightnessSeek.getGlobalVisibleRect(rect)
                Log.i(TAG, "brightness slider visible=$rect")
            }
        }
    }

    private fun showVolumePopup() {
        if (!added) return
        panelCard.visibility = View.GONE
        brightnessCard.visibility = View.GONE
        ringerCard.visibility = View.GONE
        volumeCard.visibility = View.VISIBLE
        setHandleVisible(true)
        if (::volumeSeek.isInitialized) {
            volumeSeek.progress = currentVolume()
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volumeValue.text = "${currentVolume() * 100 / max}%"
        showCard(volumeCard, "volume popup")
        volumeCard.post {
            val rect = android.graphics.Rect()
            volumeSeek.getGlobalVisibleRect(rect)
            Log.i(TAG, "volume slider visible=$rect")
        }
    }

    private fun showRingerPopup() {
        if (!added) return
        panelCard.visibility = View.GONE
        brightnessCard.visibility = View.GONE
        volumeCard.visibility = View.GONE
        ringerCard.visibility = View.VISIBLE
        setHandleVisible(true)
        refreshTileStates()
        Log.i(TAG, "sound mode current=${ringerCurrent.text}")
        showCard(ringerCard, "sound mode popup")
        ringerCard.post {
            ringerCard.forEachDescendant { view ->
                val tag = view.tag as? String ?: return@forEachDescendant
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                Log.i(TAG, "ringer button $tag screen=${loc[0]},${loc[1]} ${view.width}x${view.height}")
            }
        }
    }

    private fun android.view.ViewGroup.forEachDescendant(action: (android.view.View) -> Unit) {
        (0 until childCount).forEach { i ->
            val child = getChildAt(i)
            action(child)
            if (child is android.view.ViewGroup) child.forEachDescendant(action)
        }
    }

    private fun showCard(card: View, name: String) {
        val lp = card.layoutParams
        val widthSpec = if (lp != null && lp.width > 0) {
            View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
        } else {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        val heightSpec = if (lp != null && lp.height > 0) {
            View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY)
        } else {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        card.measure(widthSpec, heightSpec)
        val cardW = card.measuredWidth.coerceAtLeast(dp(100))
        val cardH = card.measuredHeight.coerceAtLeast(dp(100))
        val (screenW, screenH) = screenSize()

        val (ox, oy) = windowOrigin()
        val handleScreenX = buttonParams.x + ox
        val handleScreenY = buttonParams.y + oy
        val (px, py) = if (useEdgeHandle()) {
            val x = if (prefs.edgeSide == Prefs.EDGE_LEFT) {
                (edgeTouchWidthPx + dp(8)).coerceIn(dp(8), (screenW - cardW - dp(8)).coerceAtLeast(dp(8)))
            } else {
                (screenW - edgeTouchWidthPx - cardW - dp(8)).coerceIn(dp(8), (screenW - cardW - dp(8)).coerceAtLeast(dp(8)))
            }
            // Align the popup's top edge with the top of the edge handle.
            val y = handleScreenY.coerceIn(
                dp(12),
                (screenH - cardH - dp(12)).coerceAtLeast(dp(12)),
            )
            x to y
        } else {
            var x = handleScreenX + buttonSizePx + dp(8)
            if (x + cardW > screenW - dp(8)) x = handleScreenX - cardW - dp(8)
            x = x.coerceIn(dp(8), (screenW - cardW - dp(8)).coerceAtLeast(dp(8)))
            val y = handleScreenY.coerceIn(dp(8), (screenH - cardH - dp(8)).coerceAtLeast(dp(8)))
            x to y
        }

        (card.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = px - ox
            topMargin = py - oy
        }
        panelParams.flags = panelParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (!panelAdded) {
            safeAdd(panelRoot, panelParams)
            panelAdded = true
        } else {
            runCatching { windowManager.updateViewLayout(panelRoot, panelParams) }
        }
        panelShown = true
        Log.i(TAG, "$name shown at $px,$py (${cardW}x${cardH}) style=${prefs.buttonStyle} effectiveEdge=${useEdgeHandle()} side=${prefs.edgeSide}")
        card.post {
            val loc = IntArray(2)
            card.getLocationOnScreen(loc)
            Log.i(TAG, "$name screen=${loc[0]},${loc[1]} ${card.width}x${card.height}")
        }
    }

    private fun hidePanel(restoreHandle: Boolean = true) {
        if (!panelAdded) return
        panelShown = false
        panelAdded = false
        safeRemove(panelRoot)
        if (restoreHandle) setHandleVisible(true)
        Log.i(TAG, "panel hidden")
    }

    private fun overlayParams(w: Int, h: Int, flags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    /**
     * Overlay windows are laid out inside the parent display area, which is
     * inset by the display cutout (115px at top in portrait, at left in
     * landscape on this device). Window LayoutParams and card margins are
     * relative to that origin, while our saved positions are screen coords.
     */
    private fun windowOrigin(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets
            val cutout = insets.displayCutout
            val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            val x = cutout?.safeInsetLeft ?: bars.left
            val y = cutout?.safeInsetTop ?: bars.top
            return x to y
        }
        return 0 to 0
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    private fun safeAdd(view: View, params: WindowManager.LayoutParams) {
        runCatching { windowManager.addView(view, params) }
    }

    private fun safeRemove(view: View) {
        runCatching { windowManager.removeView(view) }
    }
}

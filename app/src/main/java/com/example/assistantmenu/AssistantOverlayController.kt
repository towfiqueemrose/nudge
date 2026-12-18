package com.example.assistantmenu

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs

private const val TAG = "AssistantMenu"

/**
 * Draws the floating button, the tiled menu panel and (optionally) a virtual pointer
 * straight from the accessibility service, so they float above every app.
 */
class AssistantOverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val prefs: Prefs,
    private val onAction: (MenuAction) -> Unit,
    private val onPointerTap: (Float, Float) -> Unit,
    private val onBrightnessChange: (Int) -> Unit,
    private val onVolumeChange: (Int) -> Unit,
    private val onRingerMode: (Int) -> Unit,
) {
    private val audio: AudioManager = context.getSystemService(AudioManager::class.java)
    private val night: Boolean =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private val panelColor = if (night) Color.parseColor("#2B2B2B") else Color.WHITE
    private val textColor = if (night) Color.WHITE else Color.parseColor("#1A1A1A")
    private val accentColor = if (night) Color.parseColor("#8AB4F8") else Color.parseColor("#0B57D0")
    private val buttonColor = if (night) Color.parseColor("#77E8EAED") else Color.parseColor("#77000000")

    private val buttonSizePx: Int get() = dp(prefs.buttonSizeDp)

    private lateinit var brightnessSeek: SeekBar
    private lateinit var brightnessValue: TextView
    private lateinit var volumeSeek: SeekBar
    private lateinit var volumeValue: TextView
    private lateinit var ringerCurrent: TextView
    private val tileViews = mutableListOf<View>()
    private val buttonView: View = createButton()
    private val panelCard: LinearLayout = createCard()
    private val brightnessCard: LinearLayout = createBrightnessCard()
    private val volumeCard: LinearLayout = createVolumeCard()
    private val ringerCard: LinearLayout = createRingerCard()
    private val panelRoot: FrameLayout = createPanelRoot()
    private var pointerView: View? = null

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

    fun show() {
        if (added) return
        added = true

        val (screenW, screenH) = screenSize()
        buttonParams.x = if (prefs.buttonX >= 0) prefs.buttonX.coerceIn(0, screenW - buttonSizePx)
        else screenW - buttonSizePx - dp(16)
        buttonParams.y = if (prefs.buttonY >= 0) prefs.buttonY.coerceIn(0, screenH - buttonSizePx)
        else screenH / 3

        safeAdd(buttonView, buttonParams)
        Log.i(TAG, "overlay shown button=${buttonParams.x},${buttonParams.y} size=${buttonSizePx}px")
        buttonView.post {
            val loc = IntArray(2)
            buttonView.getLocationOnScreen(loc)
            Log.i(TAG, "button screen=${loc[0]},${loc[1]} ${buttonView.width}x${buttonView.height}")
        }
        if (prefs.pointerEnabled) showPointer()
    }

    fun hide() {
        if (!added) return
        added = false
        hidePanel()
        safeRemove(buttonView)
        hidePointer()
    }

    fun refreshSettings() {
        if (!added) return
        hide()
        show()
    }

    fun setPointerEnabled(enabled: Boolean) {
        prefs.pointerEnabled = enabled
        if (enabled) showPointer() else hidePointer()
    }

    private fun createButton(): View = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(buttonColor)
        }
        alpha = prefs.opacity / 100f
        contentDescription = "Assistant menu"
        addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_accessibility)
                imageTintList = ColorStateList.valueOf(if (night) Color.WHITE else Color.DKGRAY)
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
                        originX = buttonParams.x
                        originY = buttonParams.y
                        moved = false
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startX).toInt()
                        val dy = (event.rawY - startY).toInt()
                        if (abs(dx) + abs(dy) > 6) moved = true
                        val (screenW, screenH) = screenSize()
                        buttonParams.x = (originX + dx).coerceIn(0, screenW - buttonSizePx)
                        buttonParams.y = (originY + dy).coerceIn(0, screenH - buttonSizePx)
                        runCatching { windowManager.updateViewLayout(buttonView, buttonParams) }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            prefs.buttonX = buttonParams.x
                            prefs.buttonY = buttonParams.y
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

    private fun createCard(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(26).toFloat()
            setColor(panelColor)
        }
        elevation = dp(8).toFloat()
        setPadding(dp(8), dp(8), dp(8), dp(8))

        val items = MenuAction.ordered(prefs.selectedKeys)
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
            row!!.addView(createTile(action), LinearLayout.LayoutParams(dp(74), dp(78)))
        }
    }

    private fun createTile(action: MenuAction): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        tag = "tile:${action.key}"
        tileViews.add(this)
        val out = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        if (out.resourceId != 0) setBackgroundResource(out.resourceId)
        setOnClickListener {
            Log.i(TAG, "tile clicked: ${action.key}")
            onAction(action)
            when (action.key) {
                "brightness" -> showBrightnessPopup()
                "volume" -> showVolumePopup()
                "ringer" -> showRingerPopup()
                else -> {
                    // Hiding on the same input event can let the touch fall through to the app behind.
                    panelRoot.postDelayed({ hidePanel() }, 120L)
                }
            }
        }
        addView(
            ImageView(context).apply {
                setImageResource(action.iconRes)
                imageTintList = ColorStateList.valueOf(accentColor)
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { gravity = Gravity.CENTER }
            },
        )
        addView(
            TextView(context).apply {
                text = action.shortLabel
                setTextColor(textColor)
                textSize = 11f
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER
                }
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
            cornerRadius = dp(20).toFloat()
            setColor(panelColor)
        }
        elevation = dp(8).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))

        addView(TextView(context).apply {
            text = "Brightness"
            setTextColor(textColor)
            textSize = 17f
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
                        if (night) Color.parseColor("#666666") else Color.parseColor("#CCCCCC"),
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
                }, FrameLayout.LayoutParams(dp(220), dp(56), Gravity.CENTER))
            }
            addView(sliderContainer, LinearLayout.LayoutParams(dp(64), dp(220)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
                bottomMargin = dp(8)
            })
        } else {
            addView(TextView(context).apply {
                text = "Grant 'Modify system settings' to use the slider"
                setTextColor(textColor)
                textSize = 13f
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
                            Intent(context, SettingsActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(SettingsActivity.EXTRA_OPEN_WRITE_SETTINGS, true),
                        )
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        brightnessValue = TextView(context).apply {
            text = "${brightnessPercent(currentBrightness())}%"
            setTextColor(textColor)
            textSize = 15f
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
            cornerRadius = dp(20).toFloat()
            setColor(panelColor)
        }
        elevation = dp(8).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))

        addView(TextView(context).apply {
            text = "Volume"
            setTextColor(textColor)
            textSize = 17f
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
                    if (night) Color.parseColor("#666666") else Color.parseColor("#CCCCCC"),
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
            }, FrameLayout.LayoutParams(dp(220), dp(56), Gravity.CENTER))
        }
        addView(container, LinearLayout.LayoutParams(dp(64), dp(220)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(12)
            bottomMargin = dp(8)
        })

        volumeValue = TextView(context).apply {
            text = "${currentVolume() * 100 / max}%"
            setTextColor(textColor)
            textSize = 15f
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
            cornerRadius = dp(20).toFloat()
            setColor(panelColor)
        }
        elevation = dp(8).toFloat()
        setPadding(dp(20), dp(16), dp(20), dp(16))

        addView(TextView(context).apply {
            text = "Sound mode"
            setTextColor(textColor)
            textSize = 17f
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
                    panelRoot.postDelayed({ hidePanel() }, 120L)
                }
            }, LinearLayout.LayoutParams(dp(150), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(6)
            })
        }
    }

    private fun currentVolume(): Int =
        audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))

    private fun ringerName(): String = when (audio.ringerMode) {
        AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
        AudioManager.RINGER_MODE_SILENT -> "Mute"
        else -> "General"
    }

    private fun createPanelRoot(): FrameLayout = FrameLayout(context).apply {
        setOnClickListener { postDelayed({ hidePanel() }, 120L) }
        isClickable = true
        addView(panelCard, cardLayoutParams())
        listOf(brightnessCard, volumeCard, ringerCard).forEach {
            it.visibility = View.GONE
            addView(it, cardLayoutParams())
        }
    }

    private fun cardLayoutParams() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.START,
    )

    private fun showPanel() {
        if (!added) return
        panelCard.visibility = View.VISIBLE
        brightnessCard.visibility = View.GONE
        volumeCard.visibility = View.GONE
        ringerCard.visibility = View.GONE
        showCard(panelCard, "panel")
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
        ringerCurrent.text = "Current: ${ringerName()}"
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
        card.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val cardW = card.measuredWidth.coerceAtLeast(dp(100))
        val cardH = card.measuredHeight.coerceAtLeast(dp(100))
        val (screenW, screenH) = screenSize()

        var px = buttonParams.x + buttonSizePx + dp(8)
        if (px + cardW > screenW - dp(8)) px = buttonParams.x - cardW - dp(8)
        px = px.coerceIn(dp(8), (screenW - cardW - dp(8)).coerceAtLeast(dp(8)))
        val py = buttonParams.y.coerceIn(dp(8), (screenH - cardH - dp(8)).coerceAtLeast(dp(8)))

        (card.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = px
            topMargin = py
        }
        panelParams.flags = panelParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (!panelAdded) {
            safeAdd(panelRoot, panelParams)
            panelAdded = true
        } else {
            runCatching { windowManager.updateViewLayout(panelRoot, panelParams) }
        }
        panelShown = true
        Log.i(TAG, "$name shown at $px,$py (${cardW}x${cardH})")
        card.post {
            val loc = IntArray(2)
            card.getLocationOnScreen(loc)
            Log.i(TAG, "$name screen=${loc[0]},${loc[1]} ${card.width}x${card.height}")
        }
    }

    private fun hidePanel() {
        if (!panelAdded) return
        panelShown = false
        panelAdded = false
        safeRemove(panelRoot)
    }

    private fun showPointer() {
        if (pointerView != null || !added) return
        val size = dp(28)
        val params = overlayParams(
            size,
            size,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        ).apply {
            x = screenSize().first / 2
            y = screenSize().second / 2
        }
        val view = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_pointer)
                    imageTintList = ColorStateList.valueOf(Color.WHITE)
                    layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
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
                            originX = params.x
                            originY = params.y
                            moved = false
                            return true
                        }

                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - startX).toInt()
                            val dy = (event.rawY - startY).toInt()
                            if (abs(dx) + abs(dy) > 6) moved = true
                            val (screenW, screenH) = screenSize()
                            params.x = (originX + dx).coerceIn(0, screenW - size)
                            params.y = (originY + dy).coerceIn(0, screenH - size)
                            runCatching { windowManager.updateViewLayout(v, params) }
                            return true
                        }

                        MotionEvent.ACTION_UP -> {
                            if (!moved) onPointerTap(params.x + size / 2f, params.y + size / 2f)
                            return true
                        }
                    }
                    return false
                }
            })
        }
        pointerView = view
        safeAdd(view, params)
    }

    private fun hidePointer() {
        pointerView?.let { safeRemove(it) }
        pointerView = null
    }

    private fun overlayParams(w: Int, h: Int, flags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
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

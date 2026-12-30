package com.screenmate.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.screenmate.app.capture.TaskNotificationHelper
import com.screenmate.app.data.AppStore

class OverlayDanmakuController(
    private val context: Context,
    private val onSendReply: (String) -> Unit,
    private val onCaptureClick: () -> Unit,
    private val onNextStepClick: () -> Unit,
    private val onDoneTaskClick: () -> Unit,
    private val onStopWatchClick: () -> Unit
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var orbView: View? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var danmakuContainer: LinearLayout? = null
    private var replyPanel: LinearLayout? = null
    private var bannerView: LinearLayout? = null
    private var bannerHideRunnable: Runnable? = null

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    private fun isDark(): Boolean = AppStore.settings.value.darkTheme

    fun showOverlayBanner(
        title: String,
        message: String,
        showCapture: Boolean,
        nextLabel: String? = null,
        showDone: Boolean = true,
        autoDismissMs: Long = 0L
    ) {
        mainHandler.post {
            if (!canDraw()) return@post
            hideBannerInternal()
            val dark = isDark()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(if (dark) Color.parseColor("#E61B1F29") else Color.parseColor("#ECF7F8FC"))
                    setStroke(dp(1), if (dark) Color.parseColor("#66E8C8D8") else Color.parseColor("#E6FFFFFF"))
                }
                elevation = dp(10).toFloat()
                alpha = 0f
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val iconBmp = TaskNotificationHelper.loadDisplayIconBitmap(context, 128)
            if (iconBmp != null) {
                val iv = ImageView(context).apply {
                    setImageBitmap(iconBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                        }
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        rightMargin = dp(10)
                    }
                }
                topRow.addView(iv)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleView = TextView(context).apply {
                text = title
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (dark) Color.parseColor("#F5EFF4") else Color.parseColor("#282C36"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val msgView = TextView(context).apply {
                text = message
                textSize = 12.5f
                setTextColor(if (dark) Color.parseColor("#CFCBD5") else Color.parseColor("#525866"))
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            textCol.addView(titleView)
            textCol.addView(msgView)
            topRow.addView(textCol)

            val closeBtn = TextView(context).apply {
                text = "✕"
                textSize = 13f
                setTextColor(if (dark) Color.parseColor("#A4A0AE") else Color.parseColor("#828899"))
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener { hideBannerInternal() }
            }
            topRow.addView(closeBtn)
            card.addView(topRow)

            if (showCapture || !nextLabel.isNullOrBlank() || showDone) {
                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, dp(10), 0, 0)
                }
                if (showCapture) {
                    btnRow.addView(makeChip("截屏", dark) {
                        onCaptureClick()
                    })
                }
                if (!nextLabel.isNullOrBlank()) {
                    btnRow.addView(makeChip(nextLabel, dark) {
                        onNextStepClick()
                    })
                }
                if (showDone) {
                    btnRow.addView(makeChip("完成", dark) {
                        hideBannerInternal()
                        onDoneTaskClick()
                    })
                }
                card.addView(btnRow)
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(42)
            }

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                addView(
                    card,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            wm.addView(wrapper, params)
            bannerView = wrapper
            card.animate().alpha(1f).setDuration(220).start()

            if (autoDismissMs > 0L) {
                val r = Runnable { hideBannerInternal() }
                bannerHideRunnable = r
                mainHandler.postDelayed(r, autoDismissMs)
            }
        }
    }

    fun showInteractiveStepBanner(
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit,
        onCancel: () -> Unit
    ) {
        mainHandler.post {
            if (!canDraw()) {
                onCancel()
                return@post
            }
            hideBannerInternal()
            val dark = isDark()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(if (dark) Color.parseColor("#E61B1F29") else Color.parseColor("#ECF7F8FC"))
                    setStroke(dp(1), if (dark) Color.parseColor("#66E8C8D8") else Color.parseColor("#E6FFFFFF"))
                }
                elevation = dp(10).toFloat()
                alpha = 0f
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val iconBmp = TaskNotificationHelper.loadDisplayIconBitmap(context, 128)
            if (iconBmp != null) {
                val iv = ImageView(context).apply {
                    setImageBitmap(iconBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                        }
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        rightMargin = dp(10)
                    }
                }
                topRow.addView(iv)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleView = TextView(context).apply {
                text = title
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (dark) Color.parseColor("#F5EFF4") else Color.parseColor("#282C36"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val msgView = TextView(context).apply {
                text = message
                textSize = 12.5f
                setTextColor(if (dark) Color.parseColor("#CFCBD5") else Color.parseColor("#525866"))
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            textCol.addView(titleView)
            textCol.addView(msgView)
            topRow.addView(textCol)
            card.addView(topRow)

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(10), 0, 0)
            }
            btnRow.addView(makeChip("跳过", dark) {
                hideBannerInternal()
                onCancel()
            })
            btnRow.addView(makeChip(confirmLabel.ifBlank { "做好了·截屏" }, dark) {
                hideBannerInternal()
                onConfirm()
            })
            card.addView(btnRow)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(42)
            }

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                addView(
                    card,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            wm.addView(wrapper, params)
            bannerView = wrapper
            card.animate().alpha(1f).setDuration(220).start()
        }
    }

    fun hideOverlayBanner() {
        mainHandler.post { hideBannerInternal() }
    }

    private fun hideBannerInternal() {
        bannerHideRunnable?.let { mainHandler.removeCallbacks(it) }
        bannerHideRunnable = null
        runCatching { bannerView?.let { wm.removeView(it) } }
        bannerView = null
    }

    fun showWatchOverlay() {
        mainHandler.post {
            if (!canDraw()) return@post
            hideWatchInternal()
            createDanmakuContainer()
            createOrb()
        }
    }

    fun hideWatchOverlay() {
        mainHandler.post { hideWatchInternal() }
    }

    fun hideAll() {
        mainHandler.post {
            hideWatchInternal()
            hideBannerInternal()
        }
    }

    private fun hideWatchInternal() {
        runCatching { replyPanel?.let { wm.removeView(it) } }
        runCatching { orbView?.let { wm.removeView(it) } }
        runCatching { danmakuContainer?.let { wm.removeView(it) } }
        replyPanel = null
        orbView = null
        danmakuContainer = null
    }

    private fun createDanmakuContainer() {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = dp(156)
        }
        wm.addView(container, params)
        danmakuContainer = container
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOrb() {
        val dark = isDark()
        val orb = TextView(context).apply {
            text = "✦"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(if (dark) Color.parseColor("#F3E8EE") else Color.parseColor("#383C47"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (dark) Color.parseColor("#CC1E222B") else Color.parseColor("#DDF6F7FA"))
                setStroke(dp(1), if (dark) Color.parseColor("#66E7C8D8") else Color.parseColor("#CCFFFFFF"))
            }
            elevation = dp(6).toFloat()
        }

        val size = dp(50)
        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(260)
        }

        var initX = 0
        var initY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false

        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    runCatching { wm.updateViewLayout(orb, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleReplyPanel()
                    true
                }
                else -> false
            }
        }

        wm.addView(orb, params)
        orbView = orb
        orbParams = params
    }

    fun pushDanmaku(text: String, isUser: Boolean = false) {
        mainHandler.post {
            val container = danmakuContainer ?: return@post
            val dark = isDark()
            val pill = TextView(context).apply {
                this.text = if (isUser) "我：$text" else text
                textSize = 13f
                setTextColor(if (dark) Color.parseColor("#F2EDF2") else Color.parseColor("#2F333D"))
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    val bgColor = when {
                        isUser && dark -> Color.parseColor("#D8332C38")
                        isUser && !dark -> Color.parseColor("#E4EAEFF7")
                        dark -> Color.parseColor("#CC1A1E26")
                        else -> Color.parseColor("#E0FFFFFF")
                    }
                    setColor(bgColor)
                    setStroke(dp(1), if (dark) Color.parseColor("#55E6C9D9") else Color.parseColor("#D9FFFFFF"))
                }
                alpha = 0f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            if (container.childCount >= 3) {
                container.removeViewAt(0)
            }
            container.addView(pill, lp)
            pill.animate().alpha(1f).setDuration(240).start()

            mainHandler.postDelayed({
                pill.animate().alpha(0f).setDuration(360).withEndAction {
                    runCatching { container.removeView(pill) }
                }.start()
            }, 5600)
        }
    }

    private fun toggleReplyPanel() {
        if (replyPanel != null) {
            closeReplyPanel()
            return
        }
        val dark = isDark()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(if (dark) Color.parseColor("#E81C2029") else Color.parseColor("#EEF7F8FB"))
                setStroke(dp(1), if (dark) Color.parseColor("#66E8C8D8") else Color.parseColor("#E6FFFFFF"))
            }
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "回复弹幕"
            textSize = 13f
            setTextColor(if (dark) Color.parseColor("#EFEAF0") else Color.parseColor("#303440"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val capBtn = makeChip("截屏", dark) {
            closeReplyPanel()
            onCaptureClick()
        }
        val stopBtn = makeChip("结束", dark) {
            closeReplyPanel()
            onStopWatchClick()
        }
        val closeBtn = makeChip("收起", dark) { closeReplyPanel() }

        header.addView(title)
        header.addView(capBtn)
        header.addView(stopBtn)
        header.addView(closeBtn)
        panel.addView(header)

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val input = EditText(context).apply {
            hint = "接一句弹幕..."
            textSize = 13f
            setTextColor(if (dark) Color.WHITE else Color.parseColor("#252932"))
            setHintTextColor(if (dark) Color.parseColor("#9AA0AE") else Color.parseColor("#8D93A1"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (dark) Color.parseColor("#CC262B36") else Color.parseColor("#CCFFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sendBtn = makeChip("发送", dark) {
            val msg = input.text.toString().trim()
            if (msg.isNotEmpty()) {
                input.setText("")
                closeReplyPanel()
                onSendReply(msg)
            }
        }
        inputRow.addView(input)
        inputRow.addView(sendBtn)
        panel.addView(inputRow)

        val params = WindowManager.LayoutParams(
            dp(308),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            dimAmount = 0.16f
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            y = dp(90)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        wm.addView(panel, params)
        replyPanel = panel
    }

    private fun makeChip(label: String, dark: Boolean, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(if (dark) Color.parseColor("#F3EAF0") else Color.parseColor("#353945"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (dark) Color.parseColor("#99303543") else Color.parseColor("#D9FFFFFF"))
                setStroke(dp(1), if (dark) Color.parseColor("#44E8C8D8") else Color.parseColor("#CCFFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) }
            setOnClickListener { onClick() }
        }
    }

    private fun closeReplyPanel() {
        runCatching { replyPanel?.let { wm.removeView(it) } }
        replyPanel = null
    }
}

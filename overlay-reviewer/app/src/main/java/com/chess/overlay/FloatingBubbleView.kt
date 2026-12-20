package com.chess.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.hypot

class FloatingBubbleView(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams
) : View(context) {

    private val density = resources.displayMetrics.density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEE1E232A.toInt()
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF757575.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E676.toInt()
        style = Paint.Style.FILL
    }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEE14181F.toInt()
        style = Paint.Style.FILL
    }

    private val stateTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val pillRect = RectF()

    var engineState: EngineState = EngineState.NOT_RUNNING
        set(value) {
            field = value
            updateVisuals()
            invalidate()
        }

    var isAssistanceActive = true
        set(value) {
            field = value
            updateVisuals()
            invalidate()
        }

    var hasMoveAvailable = false
        set(value) {
            field = value
            invalidate()
        }

    var onClickListener: (() -> Unit)? = null
    var onLongClickListener: (() -> Unit)? = null

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var isDragging = false
    private var isLongPressTriggered = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            isLongPressTriggered = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongClickListener?.invoke()
        }
    }

    init {
        elevation = 6f * density
        updateVisuals()
    }

    private fun stateLabel(): String = when {
        !isAssistanceActive -> "paused"
        engineState == EngineState.LOADING -> "loading…"
        engineState == EngineState.READY -> "ready"
        engineState == EngineState.THINKING -> "thinking"
        engineState == EngineState.RESTARTING -> "restarting"
        else -> "not running"
    }

    private fun updateVisuals() {
        val label = stateLabel()
        contentDescription = "Moodfish overlay: $label"
        when {
            !isAssistanceActive -> {
                ringPaint.color = 0xFF757575.toInt()
                iconPaint.color = 0xFF9E9E9E.toInt()
                stateTextPaint.color = 0xFFBDBDBD.toInt()
            }
            engineState == EngineState.LOADING -> {
                ringPaint.color = 0xFF42A5F5.toInt()
                iconPaint.color = Color.WHITE
                stateTextPaint.color = 0xFF90CAF9.toInt()
            }
            engineState == EngineState.THINKING -> {
                ringPaint.color = 0xFFFFB300.toInt()
                iconPaint.color = Color.WHITE
                stateTextPaint.color = 0xFFFFD54F.toInt()
            }
            engineState == EngineState.RESTARTING -> {
                ringPaint.color = 0xFFFF7043.toInt()
                iconPaint.color = Color.WHITE
                stateTextPaint.color = 0xFFFFAB91.toInt()
            }
            engineState == EngineState.READY -> {
                ringPaint.color = 0xFF4CAF50.toInt()
                iconPaint.color = Color.WHITE
                stateTextPaint.color = 0xFFA5D6A7.toInt()
            }
            else -> {
                ringPaint.color = 0xFF9E9E9E.toInt()
                iconPaint.color = 0xFFCFD8DC.toInt()
                stateTextPaint.color = 0xFFEF9A9A.toInt()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                initialX = layoutParams.x
                initialY = layoutParams.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                isDragging = false
                isLongPressTriggered = false

                mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY
                if (hypot(dx, dy) > touchSlop) {
                    if (!isDragging) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    val dm = resources.displayMetrics
                    val maxX = (dm.widthPixels - width).coerceAtLeast(0)
                    val maxY = (dm.heightPixels - height).coerceAtLeast(0)
                    layoutParams.x = (initialX + dx).toInt().coerceIn(0, maxX)
                    layoutParams.y = (initialY + dy).toInt().coerceIn(0, maxY)
                    try {
                        windowManager.updateViewLayout(this, layoutParams)
                    } catch (_: Exception) {}
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                if (!isLongPressTriggered && !isDragging) {
                    onClickListener?.invoke()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pillH = 16f * density
        val circleAreaH = (h - pillH - 2f * density).coerceAtLeast(24f * density)
        val strokeHalf = ringPaint.strokeWidth / 2f
        val radius = (minOf(w, circleAreaH) / 2f) - strokeHalf - 2f * density
        val cx = w / 2f
        val cy = radius + strokeHalf + 2f * density

        canvas.drawCircle(cx, cy, radius, bgPaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        val iconY = cy - ((iconPaint.descent() + iconPaint.ascent()) / 2f)
        canvas.drawText("♞", cx, iconY, iconPaint)

        if (hasMoveAvailable && isAssistanceActive && engineState == EngineState.READY) {
            val badgeX = cx + radius * 0.65f
            val badgeY = cy - radius * 0.65f
            canvas.drawCircle(badgeX, badgeY, 4.5f * density, badgePaint)
        }

        // State label pill directly beneath the circle ("ready", "thinking", "restarting", "not running")
        val label = stateLabel()
        val textW = stateTextPaint.measureText(label)
        val padH = 5f * density
        val pillW = (textW + 2f * padH).coerceAtMost(w - 2f * density)
        val pillTop = h - pillH
        pillRect.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, h)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillPaint)
        val textY = pillRect.centerY() - ((stateTextPaint.descent() + stateTextPaint.ascent()) / 2f)
        canvas.drawText(label, cx, textY, stateTextPaint)
    }
}

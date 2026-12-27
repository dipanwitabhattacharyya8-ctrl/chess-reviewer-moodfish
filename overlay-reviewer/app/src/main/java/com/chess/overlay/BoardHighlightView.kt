package com.chess.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-float screen-space geometry for the active indication arrow so BoardVisionEngine
 * can mask arrow pixels out of square sampling with zero per-pixel allocations (fixes S1).
 */
data class OverlayArrowMask(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val shaftHalfW: Float,
    val headLength: Float,
    val headHalfW: Float,
    val pad: Float = 4f
) {
    private val dx = x1 - x0
    private val dy = y1 - y0
    private val len = hypot(dx, dy)
    private val ux = if (len > 1f) dx / len else 0f
    private val uy = if (len > 1f) dy / len else 0f

    fun contains(px: Float, py: Float): Boolean {
        if (len <= 1f) return false
        val relX = px - x0
        val relY = py - y0
        val along = relX * ux + relY * uy
        if (along < -pad || along > len + pad) return false
        val perp = kotlin.math.abs(-relX * uy + relY * ux)
        val headStart = (len - headLength).coerceAtLeast(0f)
        return if (along >= headStart - pad) {
            val t = ((len - along) / headLength.coerceAtLeast(1f)).coerceIn(0f, 1f)
            perp <= t * headHalfW + pad
        } else {
            perp <= shaftHalfW + pad
        }
    }
}

class BoardHighlightView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arrowBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
        strokeJoin = Paint.Join.ROUND
        color = 0x88000000.toInt()
    }

    private val labelBackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF202020.toInt()
    }
    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = 0xFFFFFFFF.toInt()
    }
    /** S6: "R", "B" or "N" when the move promotes to less than a queen, else null. */
    private var promotionLabel: String? = null

    private val fromRectF = RectF()
    private val toRectF = RectF()
    private val arrowPath = Path()
    private var hasHighlight = false
    private var alphaRatio = 1f

    @Volatile
    private var screenArrowMask: OverlayArrowMask? = null

    val isShowing: Boolean
        get() = hasHighlight && visibility == VISIBLE

    private var dismissAnimator: ValueAnimator? = null

    var onDismissListener: (() -> Unit)? = null

    /**
     * C10: the window may be smaller than the screen and move. Its place is only known once it is laid out, so the arrow
     * is placed when it is drawn. False: placed once in [showHighlight], as in 1.3.0.
     */
    var placeWhenDrawn = false
    /** Called when the window doesn't cover the arrow after all. */
    var onArrowOutsideWindow: (() -> Unit)? = null
    private val screenFrom = Rect()
    private val screenTo = Rect()
    private val windowAt = IntArray(2)
    private var placedX = 0
    private var placedY = 0

    init {
        setBackgroundColor(0) // Transparent
    }

    fun getScreenArrowMask(): OverlayArrowMask? {
        return if (hasHighlight || visibility == VISIBLE) screenArrowMask else null
    }

    private fun buildArrowGeometry(
        xStartCenter: Float,
        yStartCenter: Float,
        xEndCenter: Float,
        yEndCenter: Float,
        sq: Float
    ): OverlayArrowMask? {
        val dx = xEndCenter - xStartCenter
        val dy = yEndCenter - yStartCenter
        val dist = hypot(dx, dy)
        if (dist < sq * 0.35f) return null
        val ux = dx / dist
        val uy = dy / dist
        val startInset = sq * 0.16f
        val x0 = xStartCenter + ux * startInset
        val y0 = yStartCenter + uy * startInset
        val shaftHalfW = (sq * 0.055f).coerceAtLeast(4f * density)
        val headLength = (sq * 0.24f).coerceAtMost((dist - startInset) * 0.65f)
        val headHalfW = (sq * 0.145f).coerceAtLeast(10f * density)
        return OverlayArrowMask(
            x0 = x0,
            y0 = y0,
            x1 = xEndCenter,
            y1 = yEndCenter,
            shaftHalfW = shaftHalfW,
            headLength = headLength,
            headHalfW = headHalfW
        )
    }

    private fun rebuildArrowPath(mask: OverlayArrowMask, vx: Int, vy: Int) {
        arrowPath.reset()
        val x0 = mask.x0 - vx
        val y0 = mask.y0 - vy
        val x1 = mask.x1 - vx
        val y1 = mask.y1 - vy
        val dx = x1 - x0
        val dy = y1 - y0
        val len = hypot(dx, dy)
        if (len <= 1f) return
        val ux = dx / len
        val uy = dy / len
        val px = -uy
        val py = ux
        val baseLen = (len - mask.headLength).coerceAtLeast(0f)
        val bx = x0 + ux * baseLen
        val by = y0 + uy * baseLen

        arrowPath.moveTo(x0 + px * mask.shaftHalfW, y0 + py * mask.shaftHalfW)
        arrowPath.lineTo(bx + px * mask.shaftHalfW, by + py * mask.shaftHalfW)
        arrowPath.lineTo(bx + px * mask.headHalfW, by + py * mask.headHalfW)
        arrowPath.lineTo(x1, y1)
        arrowPath.lineTo(bx - px * mask.headHalfW, by - py * mask.headHalfW)
        arrowPath.lineTo(bx - px * mask.shaftHalfW, by - py * mask.shaftHalfW)
        arrowPath.lineTo(x0 - px * mask.shaftHalfW, y0 - py * mask.shaftHalfW)
        arrowPath.close()
    }

    fun showHighlight(
        fromBounds: Rect,
        toBounds: Rect,
        resigned: Boolean = false,
        promotion: Char? = null
    ) {
        dismissAnimator?.cancel()
        dismissAnimator = null
        alphaRatio = 1f
        promotionLabel = promotion?.lowercaseChar()?.takeIf { it in "rbn" }?.uppercase()

        val baseRgb = if (resigned) 0xEF5350 else 0x00E676
        strokePaint.color = (0xFF shl 24) or baseRgb
        arrowFillPaint.color = (0xD9 shl 24) or baseRgb

        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val vx = loc[0]
        val vy = loc[1]

        fromRectF.set(
            (fromBounds.left - vx).toFloat(),
            (fromBounds.top - vy).toFloat(),
            (fromBounds.right - vx).toFloat(),
            (fromBounds.bottom - vy).toFloat()
        )
        toRectF.set(
            (toBounds.left - vx).toFloat(),
            (toBounds.top - vy).toFloat(),
            (toBounds.right - vx).toFloat(),
            (toBounds.bottom - vy).toFloat()
        )

        val sq = min(fromBounds.width(), fromBounds.height()).toFloat().coerceAtLeast(32f)
        val mask = buildArrowGeometry(
            fromBounds.exactCenterX(),
            fromBounds.exactCenterY(),
            toBounds.exactCenterX(),
            toBounds.exactCenterY(),
            sq
        )
        screenArrowMask = mask
        if (mask != null) {
            rebuildArrowPath(mask, vx, vy)
        } else {
            arrowPath.reset()
        }

        hasHighlight = true
        visibility = VISIBLE
        invalidate()
        if (placeWhenDrawn) {
            screenFrom.set(fromBounds)
            screenTo.set(toBounds)
            placedX = vx
            placedY = vy
        }
    }

    private fun placeInWindow() {
        if (fromRectF.isEmpty) return
        getLocationOnScreen(windowAt)
        val dx = placedX - windowAt[0]
        val dy = placedY - windowAt[1]
        if (dx != 0 || dy != 0) {
            placedX = windowAt[0]
            placedY = windowAt[1]
            fromRectF.set((screenFrom.left - placedX).toFloat(), (screenFrom.top - placedY).toFloat(), (screenFrom.right - placedX).toFloat(), (screenFrom.bottom - placedY).toFloat())
            toRectF.set((screenTo.left - placedX).toFloat(), (screenTo.top - placedY).toFloat(), (screenTo.right - placedX).toFloat(), (screenTo.bottom - placedY).toFloat())
            screenArrowMask?.let { rebuildArrowPath(it, placedX, placedY) }
        }
        val covered = min(fromRectF.left, toRectF.left) >= 0f && min(fromRectF.top, toRectF.top) >= 0f &&
            max(fromRectF.right, toRectF.right) <= width && max(fromRectF.bottom, toRectF.bottom) <= height
        if (!covered) onArrowOutsideWindow?.invoke()
    }

    fun dismissImmediate() {
        hasHighlight = false
        screenArrowMask = null
        dismissAnimator?.cancel()
        dismissAnimator = null
        visibility = GONE
        alphaRatio = 1f
        fromRectF.setEmpty()
        toRectF.setEmpty()
        arrowPath.reset()
    }

    fun dismiss() {
        if (!hasHighlight && visibility != VISIBLE) return

        hasHighlight = false
        dismissAnimator?.cancel()
        dismissAnimator = ValueAnimator.ofFloat(alphaRatio, 0f).apply {
            duration = 150
            addUpdateListener { anim ->
                alphaRatio = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    visibility = GONE
                    screenArrowMask = null
                    alphaRatio = 1f
                    fromRectF.setEmpty()
                    toRectF.setEmpty()
                    arrowPath.reset()
                    onDismissListener?.invoke()
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasHighlight && alphaRatio <= 0f) return
        if (alphaRatio <= 0f) return
        if (placeWhenDrawn) placeInWindow()

        strokePaint.alpha = (0xFF * alphaRatio).toInt()
        arrowFillPaint.alpha = (0xD9 * alphaRatio).toInt()
        arrowBorderPaint.alpha = (0x88 * alphaRatio).toInt()

        val cornerRadius = 4.5f * density

        if (!fromRectF.isEmpty) {
            canvas.drawRoundRect(fromRectF, cornerRadius, cornerRadius, strokePaint)
        }

        if (!toRectF.isEmpty) {
            canvas.drawRoundRect(toRectF, cornerRadius, cornerRadius, strokePaint)
        }

        if (!arrowPath.isEmpty) {
            canvas.drawPath(arrowPath, arrowFillPaint)
            canvas.drawPath(arrowPath, arrowBorderPaint)
        }

        // At the far edge of the square, between the points the board reader samples (patch from 0.20, corners at 0.08).
        val label = promotionLabel
        if (label != null && !toRectF.isEmpty) {
            val s = toRectF.width()
            val cy = toRectF.top + s * 0.1f
            labelBackPaint.alpha = (0xFF * alphaRatio).toInt()
            labelTextPaint.alpha = (0xFF * alphaRatio).toInt()
            labelTextPaint.textSize = s * 0.16f
            canvas.drawCircle(toRectF.centerX(), cy, s * 0.095f, labelBackPaint)
            canvas.drawText(label, toRectF.centerX(), cy - (labelTextPaint.ascent() + labelTextPaint.descent()) / 2f, labelTextPaint)
        }
    }
}

package com.mhrahmankwoshik.chessy.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.mhrahmankwoshik.chessy.R
import com.mhrahmankwoshik.chessy.engine.Evaluation

/**
 * Vertical evaluation bar drawn beside the board. White's share grows from White's side of
 * the board, so it follows [isFlipped] the same way [ChessBoardView] does.
 */
class EvalBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Null while there is no evaluation yet, or the eval bridge is unreachable. */
    var evaluation: Evaluation? = null
        set(value) {
            field = value
            animateTo(value?.let { whiteFraction(it) } ?: 0.5f)
        }

    /** True when the eval bridge could not be reached; the bar is drawn greyed out. */
    var isUnavailable: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** Same meaning as [ChessBoardView.isFlipped]: true puts Black at the bottom. */
    var isFlipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var whiteShare = 0.5f
    private var animator: ValueAnimator? = null

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2F2F2") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A3A3A") }
    private val unavailablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.customSurfaceElevated)
    }
    private val midlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.primaryOrange)
        alpha = 160
    }
    private val textOnWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A3A3A")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val textOnBlack = Paint(textOnWhite).apply { color = Color.parseColor("#F2F2F2") }
    private val clipRect = RectF()
    private val clipPath = Path()
    private val cornerRadius = resources.displayMetrics.density * 3f

    private fun animateTo(target: Float) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(whiteShare, target).apply {
            duration = 350
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                whiteShare = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val textSize = w * 0.42f
        textOnWhite.textSize = textSize
        textOnBlack.textSize = textSize
        midlinePaint.strokeWidth = resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        clipRect.set(0f, 0f, w, h)

        if (isUnavailable) {
            canvas.drawRoundRect(clipRect, cornerRadius, cornerRadius, unavailablePaint)
            return
        }

        // Clip once to a rounded rectangle, then paint the two halves as plain rectangles.
        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(clipRect, cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val whiteHeight = h * whiteShare
        if (!isFlipped) {
            // White at the bottom
            canvas.drawRect(0f, 0f, w, h - whiteHeight, blackPaint)
            canvas.drawRect(0f, h - whiteHeight, w, h, whitePaint)
        } else {
            canvas.drawRect(0f, 0f, w, whiteHeight, whitePaint)
            canvas.drawRect(0f, whiteHeight, w, h, blackPaint)
        }
        canvas.drawLine(0f, h / 2f, w, h / 2f, midlinePaint)

        evaluation?.let { eval ->
            // Label sits at the end of the bar belonging to the side that is better.
            val whiteAtBottom = !isFlipped
            val atBottom = eval.favoursWhite == whiteAtBottom
            val paint = if (eval.favoursWhite) textOnWhite else textOnBlack
            // The bar's colour already says who is better, so the sign is dropped to save width.
            val label = eval.label.trimStart('+', '-')
            val pad = w * 0.25f
            val y = if (atBottom) h - pad else pad - paint.ascent()
            canvas.drawText(label, w / 2f, y, paint)
        }
        canvas.restoreToCount(save)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        /** Maps an evaluation to White's share of the bar, using Lichess's win-chance curve. */
        fun whiteFraction(eval: Evaluation): Float {
            if (eval.mateIn != null) return if (eval.favoursWhite) 1f else 0f
            return (eval.whiteWinPercent / 100.0).toFloat().coerceIn(0.04f, 0.96f)
        }
    }
}

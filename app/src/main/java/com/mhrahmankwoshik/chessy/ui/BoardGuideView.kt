package com.mhrahmankwoshik.chessy.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.mhrahmankwoshik.chessy.scan.Perspective
import com.mhrahmankwoshik.chessy.scan.Pt
import kotlin.math.min

/**
 * Camera overlay: a centered square to line the board up with, a faint 8x8 grid inside it,
 * and everything outside dimmed. [guideRect] is the square in this view's coordinates. Once
 * the board is found in the live picture, its outline and grid ([detected]) are drawn instead.
 */
class BoardGuideView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    val guideRect = RectF()

    /** The board found in the live picture, in this view's coordinates; null while searching. */
    var detected: List<Pt>? = null
        set(value) {
            field = value
            invalidate()
        }

    private val foundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 76, 175, 80)
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }
    private val foundGridPaint = Paint(foundPaint).apply {
        color = Color.argb(150, 76, 175, 80)
        strokeWidth = 1.2f * resources.displayMetrics.density
    }

    private val density = resources.displayMetrics.density
    private val dimPaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 230, 74, 25)
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val dimPath = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = min(w, h) * GUIDE_FRACTION
        guideRect.set((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2)
        dimPath.reset()
        dimPath.fillType = Path.FillType.EVEN_ODD
        dimPath.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        dimPath.addRect(guideRect, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val found = detected
        if (found != null) {
            val p = Perspective(found)
            for (k in 0..8) {
                val t = k / 8.0
                val paint = if (k == 0 || k == 8) foundPaint else foundGridPaint
                val a = p.map(t, 0.0)
                val b = p.map(t, 1.0)
                canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), paint)
                val c = p.map(0.0, t)
                val d = p.map(1.0, t)
                canvas.drawLine(c.x.toFloat(), c.y.toFloat(), d.x.toFloat(), d.y.toFloat(), paint)
            }
            return
        }
        canvas.drawPath(dimPath, dimPaint)
        val cell = guideRect.width() / 8
        for (k in 1..7) {
            canvas.drawLine(guideRect.left + k * cell, guideRect.top, guideRect.left + k * cell, guideRect.bottom, gridPaint)
            canvas.drawLine(guideRect.left, guideRect.top + k * cell, guideRect.right, guideRect.top + k * cell, gridPaint)
        }
        canvas.drawRect(guideRect, framePaint)
    }

    private companion object {
        const val GUIDE_FRACTION = 0.88f
    }
}

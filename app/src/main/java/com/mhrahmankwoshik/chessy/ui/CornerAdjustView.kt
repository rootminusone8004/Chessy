package com.mhrahmankwoshik.chessy.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.mhrahmankwoshik.chessy.scan.Perspective
import com.mhrahmankwoshik.chessy.scan.Pt
import kotlin.math.hypot
import kotlin.math.min

/**
 * Shows a picture with the board's four corners as handles to drag onto the board, and the
 * 8x8 grid they imply, so the user can see when the squares line up. Corners are kept in
 * image pixels, ordered top-left, top-right, bottom-right, bottom-left.
 */
class CornerAdjustView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var bitmap: Bitmap? = null
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var corners: List<Pt> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val imageRect = RectF()
    private var dragging = -1

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 230, 74, 25)
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
    }
    private val edgePaint = Paint(gridPaint).apply { strokeWidth = 2.5f * density }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 230, 74, 25)
        style = Paint.Style.FILL
    }
    private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2f * density
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        imageRect.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        canvas.drawBitmap(bmp, null, imageRect, null)
        if (corners.size != 4) return

        val p = Perspective(corners)
        for (k in 0..8) {
            val t = k / 8.0
            val paint = if (k == 0 || k == 8) edgePaint else gridPaint
            drawLine(canvas, p.map(t, 0.0), p.map(t, 1.0), paint)
            drawLine(canvas, p.map(0.0, t), p.map(1.0, t), paint)
        }
        val r = HANDLE_RADIUS_DP * density
        for (c in corners) {
            val x = toViewX(c.x)
            val y = toViewY(c.y)
            canvas.drawCircle(x, y, r, handlePaint)
            canvas.drawCircle(x, y, r, handleRing)
        }
    }

    private fun drawLine(canvas: Canvas, a: Pt, b: Pt, paint: Paint) {
        canvas.drawLine(toViewX(a.x), toViewY(a.y), toViewX(b.x), toViewY(b.y), paint)
    }

    private fun imageScale() = imageRect.width() / (bitmap?.width ?: 1)
    private fun toViewX(x: Double) = (imageRect.left + x * imageScale()).toFloat()
    private fun toViewY(y: Double) = (imageRect.top + y * imageScale()).toFloat()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        if (corners.size != 4) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val nearest = corners.indices.minByOrNull {
                    hypot(toViewX(corners[it].x) - event.x, toViewY(corners[it].y) - event.y)
                } ?: return false
                val distance = hypot(toViewX(corners[nearest].x) - event.x, toViewY(corners[nearest].y) - event.y)
                if (distance > TOUCH_SLOP_DP * density) return false
                dragging = nearest
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging < 0) return false
                val x = ((event.x - imageRect.left) / imageScale()).toDouble().coerceIn(0.0, bmp.width.toDouble())
                val y = ((event.y - imageRect.top) / imageScale()).toDouble().coerceIn(0.0, bmp.height.toDouble())
                corners = corners.toMutableList().also { it[dragging] = Pt(x, y) }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = -1
                return true
            }
        }
        return false
    }

    private companion object {
        const val HANDLE_RADIUS_DP = 14f
        const val TOUCH_SLOP_DP = 48f
    }
}

package com.todobom.opennotescanner.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive 4-corner perspective crop overlay with edge midpoint dragging
 * and a 2.2x circular magnifier loupe while dragging. Zero allocations in onDraw().
 */
class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var bitmap: Bitmap? = null
    private val corners01 = floatArrayOf(0.06f, 0.06f, 0.94f, 0.06f, 0.94f, 0.94f, 0.06f, 0.94f)
    private val imageRect = RectF()
    private val bitmapSrcRect = android.graphics.Rect()
    private val polyPath = Path()
    private val scrimPath = Path()
    private val loupeClipPath = Path()
    private val loupeMatrix = Matrix()

    private val density = resources.displayMetrics.density
    private val paddingPx = 20f * density
    private val handleRadius = 12f * density
    private val touchRadius = 32f * density
    private val loupeRadius = 52f * density

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(42, 168, 122)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(27, 107, 80)
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val edgeHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val loupeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val loupeCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(42, 168, 122)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    private var activeCorner = -1
    private var activeEdge = -1
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    var onCornersChanged: (() -> Unit)? = null

    fun setBitmapAndCorners(bmp: Bitmap?, initialCorners: FloatArray?) {
        bitmap = bmp
        if (initialCorners != null && initialCorners.size >= 8) {
            System.arraycopy(initialCorners, 0, corners01, 0, 8)
        }
        computeImageRect()
        invalidate()
    }

    fun setCorners(newCorners: FloatArray) {
        if (newCorners.size >= 8) {
            System.arraycopy(newCorners, 0, corners01, 0, 8)
            invalidate()
            onCornersChanged?.invoke()
        }
    }

    fun getNormalizedCorners(): FloatArray = corners01.copyOf()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImageRect()
    }

    private fun computeImageRect() {
        val bmp = bitmap ?: run {
            imageRect.setEmpty()
            return
        }
        val availW = max(1f, width - paddingPx * 2f)
        val availH = max(1f, height - paddingPx * 2f)
        val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val left = (width - drawW) * 0.5f
        val top = (height - drawH) * 0.5f
        imageRect.set(left, top, left + drawW, top + drawH)
        bitmapSrcRect.set(0, 0, bmp.width, bmp.height)
    }

    private fun cornerScreenX(idx: Int): Float = imageRect.left + corners01[idx * 2] * imageRect.width()
    private fun cornerScreenY(idx: Int): Float = imageRect.top + corners01[idx * 2 + 1] * imageRect.height()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled || imageRect.isEmpty) return

        canvas.drawBitmap(bmp, bitmapSrcRect, imageRect, bitmapPaint)

        val x0 = cornerScreenX(0); val y0 = cornerScreenY(0)
        val x1 = cornerScreenX(1); val y1 = cornerScreenY(1)
        val x2 = cornerScreenX(2); val y2 = cornerScreenY(2)
        val x3 = cornerScreenX(3); val y3 = cornerScreenY(3)

        polyPath.reset()
        polyPath.moveTo(x0, y0)
        polyPath.lineTo(x1, y1)
        polyPath.lineTo(x2, y2)
        polyPath.lineTo(x3, y3)
        polyPath.close()

        scrimPath.reset()
        scrimPath.addRect(imageRect, Path.Direction.CW)
        scrimPath.addPath(polyPath)
        scrimPath.fillType = Path.FillType.EVEN_ODD
        canvas.drawPath(scrimPath, scrimPaint)

        canvas.drawPath(polyPath, borderPaint)

        // Draw 4 edge midpoint pills
        val mids = floatArrayOf(
            (x0 + x1) * 0.5f, (y0 + y1) * 0.5f,
            (x1 + x2) * 0.5f, (y1 + y2) * 0.5f,
            (x2 + x3) * 0.5f, (y2 + y3) * 0.5f,
            (x3 + x0) * 0.5f, (y3 + y0) * 0.5f
        )
        for (i in 0 until 4) {
            canvas.drawCircle(mids[i * 2], mids[i * 2 + 1], 5.5f * density, edgeHandlePaint)
            canvas.drawCircle(mids[i * 2], mids[i * 2 + 1], 5.5f * density, handleStrokePaint)
        }

        // Draw 4 draggable corners
        for (i in 0 until 4) {
            val cx = cornerScreenX(i)
            val cy = cornerScreenY(i)
            val r = if (activeCorner == i) handleRadius * 1.2f else handleRadius
            canvas.drawCircle(cx, cy, r, handleFillPaint)
            canvas.drawCircle(cx, cy, r, handleStrokePaint)
        }

        // Draw 2.2x magnifier loupe when dragging a corner
        if (activeCorner in 0..3) {
            drawLoupe(canvas, bmp, cornerScreenX(activeCorner), cornerScreenY(activeCorner))
        }
    }

    private fun drawLoupe(canvas: Canvas, bmp: Bitmap, focusX: Float, focusY: Float) {
        val margin = 16f * density
        // Place loupe on opposite horizontal side from the dragged corner so finger never covers it.
        val cx = if (focusX < width * 0.5f) width - margin - loupeRadius else margin + loupeRadius
        val cy = margin + loupeRadius

        val bmpX = ((focusX - imageRect.left) / imageRect.width()) * bmp.width
        val bmpY = ((focusY - imageRect.top) / imageRect.height()) * bmp.height
        val zoom = (imageRect.width() / bmp.width) * 2.2f

        loupeClipPath.reset()
        loupeClipPath.addCircle(cx, cy, loupeRadius, Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.clipPath(loupeClipPath)
        canvas.drawColor(Color.BLACK)
        loupeMatrix.reset()
        loupeMatrix.postTranslate(-bmpX, -bmpY)
        loupeMatrix.postScale(zoom, zoom)
        loupeMatrix.postTranslate(cx, cy)
        canvas.drawBitmap(bmp, loupeMatrix, bitmapPaint)

        // Crosshair
        val arm = 14f * density
        canvas.drawLine(cx - arm, cy, cx + arm, cy, loupeCrossPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, loupeCrossPaint)
        canvas.restoreToCount(saveCount)

        canvas.drawCircle(cx, cy, loupeRadius, loupeBorderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null || imageRect.isEmpty) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                activeCorner = findNearestCorner(event.x, event.y)
                activeEdge = if (activeCorner < 0) findNearestEdgeMidpoint(event.x, event.y) else -1
                if (activeCorner >= 0 || activeEdge >= 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeCorner in 0..3) {
                    val nx = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
                    val ny = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
                    corners01[activeCorner * 2] = nx
                    corners01[activeCorner * 2 + 1] = ny
                    invalidate()
                    return true
                } else if (activeEdge in 0..3) {
                    val dx = (event.x - lastTouchX) / imageRect.width()
                    val dy = (event.y - lastTouchY) / imageRect.height()
                    val cA = activeEdge
                    val cB = (activeEdge + 1) % 4
                    corners01[cA * 2] = (corners01[cA * 2] + dx).coerceIn(0f, 1f)
                    corners01[cA * 2 + 1] = (corners01[cA * 2 + 1] + dy).coerceIn(0f, 1f)
                    corners01[cB * 2] = (corners01[cB * 2] + dx).coerceIn(0f, 1f)
                    corners01[cB * 2 + 1] = (corners01[cB * 2 + 1] + dy).coerceIn(0f, 1f)
                    lastTouchX = event.x
                    lastTouchY = event.y
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val changed = activeCorner >= 0 || activeEdge >= 0
                activeCorner = -1
                activeEdge = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                if (changed) onCornersChanged?.invoke()
                return changed
            }
        }
        return super.onTouchEvent(event)
    }

    private fun findNearestCorner(x: Float, y: Float): Int {
        var bestIdx = -1
        var bestDist = touchRadius
        for (i in 0 until 4) {
            val d = hypot(x - cornerScreenX(i), y - cornerScreenY(i))
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun findNearestEdgeMidpoint(x: Float, y: Float): Int {
        var bestIdx = -1
        var bestDist = touchRadius
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val mx = (cornerScreenX(i) + cornerScreenX(j)) * 0.5f
            val my = (cornerScreenY(i) + cornerScreenY(j)) * 0.5f
            val d = hypot(x - mx, y - my)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }
}

package com.todobom.opennotescanner.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.todobom.opennotescanner.helpers.WatermarkHelper
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive privacy redaction (mosaic & solid blackout brush), free rectangular crop,
 * and tiled anti-theft watermark preview view. Zero allocations in hot draw loops.
 */
class RedactOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class ToolMode { MOSAIC, BLACKOUT, FREE_CROP, WATERMARK }

    data class RedactStroke(
        val isMosaic: Boolean,
        val radiusNorm: Float,
        val points: MutableList<PointF>
    )

    private var sourceBitmap: Bitmap? = null
    private val imageRect = RectF()
    private val srcRect = Rect()
    private val strokes = ArrayList<RedactStroke>()
    private var activeStroke: RedactStroke? = null

    private val cropNorm = RectF(0f, 0f, 1f, 1f)
    private var activeCropHandle = -1 // 0=TL, 1=TR, 2=BR, 3=BL

    var toolMode: ToolMode = ToolMode.MOSAIC
        set(value) {
            field = value
            invalidate()
        }

    var brushRadiusNorm: Float = 0.032f
    var watermarkText: String = ""
        set(value) {
            field = value
            invalidate()
        }
    var watermarkAlpha: Float = 0.24f
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val paddingPx = 12f * density
    private val handleRadius = 11f * density
    private val touchRadius = 28f * density

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mosaicPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 128, 138, 132)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blackoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 22, 20)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cropScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(34, 211, 118)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(27, 138, 76)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val strokePath = Path()
    private val scrimPath = Path()
    private val cropScreenRect = RectF()

    fun setBitmap(bmp: Bitmap?) {
        sourceBitmap = bmp
        computeImageRect()
        invalidate()
    }

    fun undoStroke(): Boolean {
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.lastIndex)
        invalidate()
        return true
    }

    fun resetAll() {
        strokes.clear()
        cropNorm.set(0f, 0f, 1f, 1f)
        watermarkText = ""
        invalidate()
    }

    fun hasChanges(): Boolean {
        val cropped = cropNorm.left > 0.005f || cropNorm.top > 0.005f ||
            cropNorm.right < 0.995f || cropNorm.bottom < 0.995f
        return strokes.isNotEmpty() || cropped || watermarkText.isNotBlank()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImageRect()
    }

    private fun computeImageRect() {
        val bmp = sourceBitmap ?: run {
            imageRect.setEmpty()
            return
        }
        val availW = max(1f, width - paddingPx * 2f)
        val availH = max(1f, height - paddingPx * 2f)
        val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (width - dw) * 0.5f
        val top = (height - dh) * 0.5f
        imageRect.set(left, top, left + dw, top + dh)
        srcRect.set(0, 0, bmp.width, bmp.height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = sourceBitmap ?: return
        if (bmp.isRecycled || imageRect.isEmpty) return

        canvas.drawBitmap(bmp, srcRect, imageRect, bitmapPaint)

        // Draw redaction strokes
        val minEdge = min(imageRect.width(), imageRect.height())
        for (stroke in strokes) {
            drawStrokeOnCanvas(canvas, stroke, imageRect, minEdge)
        }

        // Draw watermark preview clipped to image bounds
        if (watermarkText.isNotBlank()) {
            val save = canvas.save()
            canvas.clipRect(imageRect)
            canvas.translate(imageRect.left, imageRect.top)
            WatermarkHelper.drawTiledWatermark(
                canvas,
                imageRect.width().toInt(),
                imageRect.height().toInt(),
                watermarkText,
                watermarkAlpha
            )
            canvas.restoreToCount(save)
        }

        // Draw free crop rectangle overlay
        if (toolMode == ToolMode.FREE_CROP ||
            cropNorm.left > 0.005f || cropNorm.top > 0.005f ||
            cropNorm.right < 0.995f || cropNorm.bottom < 0.995f
        ) {
            cropScreenRect.set(
                imageRect.left + cropNorm.left * imageRect.width(),
                imageRect.top + cropNorm.top * imageRect.height(),
                imageRect.left + cropNorm.right * imageRect.width(),
                imageRect.top + cropNorm.bottom * imageRect.height()
            )
            scrimPath.reset()
            scrimPath.addRect(imageRect, Path.Direction.CW)
            scrimPath.addRect(cropScreenRect, Path.Direction.CW)
            scrimPath.fillType = Path.FillType.EVEN_ODD
            canvas.drawPath(scrimPath, cropScrimPaint)
            canvas.drawRect(cropScreenRect, cropBorderPaint)

            if (toolMode == ToolMode.FREE_CROP) {
                val xs = floatArrayOf(cropScreenRect.left, cropScreenRect.right, cropScreenRect.right, cropScreenRect.left)
                val ys = floatArrayOf(cropScreenRect.top, cropScreenRect.top, cropScreenRect.bottom, cropScreenRect.bottom)
                for (i in 0..3) {
                    canvas.drawCircle(xs[i], ys[i], handleRadius, handleFillPaint)
                    canvas.drawCircle(xs[i], ys[i], handleRadius, handleStrokePaint)
                }
            }
        }
    }

    private fun drawStrokeOnCanvas(canvas: Canvas, stroke: RedactStroke, bounds: RectF, minEdge: Float) {
        if (stroke.points.isEmpty()) return
        val paint = if (stroke.isMosaic) mosaicPreviewPaint else blackoutPaint
        paint.strokeWidth = max(6f, stroke.radiusNorm * minEdge * 2f)
        strokePath.reset()
        val p0 = stroke.points[0]
        strokePath.moveTo(bounds.left + p0.x * bounds.width(), bounds.top + p0.y * bounds.height())
        if (stroke.points.size == 1) {
            strokePath.lineTo(
                bounds.left + p0.x * bounds.width() + 0.5f,
                bounds.top + p0.y * bounds.height() + 0.5f
            )
        } else {
            for (i in 1 until stroke.points.size) {
                val pt = stroke.points[i]
                strokePath.lineTo(bounds.left + pt.x * bounds.width(), bounds.top + pt.y * bounds.height())
            }
        }
        canvas.drawPath(strokePath, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (sourceBitmap == null || imageRect.isEmpty) return false
        when (toolMode) {
            ToolMode.MOSAIC, ToolMode.BLACKOUT -> return handleBrushTouch(event)
            ToolMode.FREE_CROP -> return handleCropTouch(event)
            ToolMode.WATERMARK -> return false
        }
    }

    private fun handleBrushTouch(event: MotionEvent): Boolean {
        val nx = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
        val ny = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!imageRect.contains(event.x, event.y)) return false
                val s = RedactStroke(toolMode == ToolMode.MOSAIC, brushRadiusNorm, mutableListOf(PointF(nx, ny)))
                strokes.add(s)
                activeStroke = s
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                activeStroke?.points?.add(PointF(nx, ny))
                invalidate()
                return activeStroke != null
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeStroke = null
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return false
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        val xs = floatArrayOf(
            imageRect.left + cropNorm.left * imageRect.width(),
            imageRect.left + cropNorm.right * imageRect.width(),
            imageRect.left + cropNorm.right * imageRect.width(),
            imageRect.left + cropNorm.left * imageRect.width()
        )
        val ys = floatArrayOf(
            imageRect.top + cropNorm.top * imageRect.height(),
            imageRect.top + cropNorm.top * imageRect.height(),
            imageRect.top + cropNorm.bottom * imageRect.height(),
            imageRect.top + cropNorm.bottom * imageRect.height()
        )
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeCropHandle = -1
                var bestDist = touchRadius
                for (i in 0..3) {
                    val d = hypot(event.x - xs[i], event.y - ys[i])
                    if (d < bestDist) {
                        bestDist = d
                        activeCropHandle = i
                    }
                }
                if (activeCropHandle >= 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeCropHandle < 0) return false
                val nx = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
                val ny = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
                val minSpan = 0.08f
                when (activeCropHandle) {
                    0 -> {
                        cropNorm.left = min(nx, cropNorm.right - minSpan)
                        cropNorm.top = min(ny, cropNorm.bottom - minSpan)
                    }
                    1 -> {
                        cropNorm.right = max(nx, cropNorm.left + minSpan)
                        cropNorm.top = min(ny, cropNorm.bottom - minSpan)
                    }
                    2 -> {
                        cropNorm.right = max(nx, cropNorm.left + minSpan)
                        cropNorm.bottom = max(ny, cropNorm.top + minSpan)
                    }
                    3 -> {
                        cropNorm.left = min(nx, cropNorm.right - minSpan)
                        cropNorm.bottom = max(ny, cropNorm.top + minSpan)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeCropHandle = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return false
    }

    /**
     * Renders irreversible pixel-level mosaic, solid blackout, free crop, and watermark
     * onto a full-resolution copy of [fullResSource]. Call on a background thread.
     */
    fun renderFinalBitmap(fullResSource: Bitmap): Bitmap {
        val w = fullResSource.width
        val h = fullResSource.height
        val mutable = fullResSource.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(mutable)
        val minEdge = min(w, h).toFloat()

        // 1. Apply genuine mosaic pixelation blocks along mosaic strokes
        val mosaicStrokes = strokes.filter { it.isMosaic }
        if (mosaicStrokes.isNotEmpty()) {
            val blockSize = max(10, (minEdge / 42f).toInt())
            val smallW = max(1, w / blockSize)
            val smallH = max(1, h / blockSize)
            val pixelatedSmall = Bitmap.createScaledBitmap(fullResSource, smallW, smallH, false)
            val pixelatedFull = Bitmap.createScaledBitmap(pixelatedSmall, w, h, false)
            pixelatedSmall.recycle()

            val maskBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val maskCanvas = Canvas(maskBitmap)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val fullBounds = RectF(0f, 0f, w.toFloat(), h.toFloat())
            for (s in mosaicStrokes) {
                maskPaint.strokeWidth = max(12f, s.radiusNorm * minEdge * 2f)
                val path = Path()
                val p0 = s.points[0]
                path.moveTo(p0.x * w, p0.y * h)
                if (s.points.size == 1) {
                    path.lineTo(p0.x * w + 1f, p0.y * h + 1f)
                } else {
                    for (i in 1 until s.points.size) {
                        path.lineTo(s.points[i].x * w, s.points[i].y * h)
                    }
                }
                maskCanvas.drawPath(path, maskPaint)
            }

            // Composite pixelatedFull through maskBitmap onto mutable
            val maskedMosaic = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val compCanvas = Canvas(maskedMosaic)
            compCanvas.drawBitmap(maskBitmap, 0f, 0f, null)
            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            }
            compCanvas.drawBitmap(pixelatedFull, 0f, 0f, xferPaint)
            canvas.drawBitmap(maskedMosaic, 0f, 0f, null)

            maskedMosaic.recycle()
            maskBitmap.recycle()
            pixelatedFull.recycle()
            fullBounds.isEmpty // keep clean
        }

        // 2. Apply irreversible solid blackout strokes
        val blackoutStrokes = strokes.filter { !it.isMosaic }
        if (blackoutStrokes.isNotEmpty()) {
            val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 22, 20)
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (s in blackoutStrokes) {
                solidPaint.strokeWidth = max(12f, s.radiusNorm * minEdge * 2f)
                val path = Path()
                val p0 = s.points[0]
                path.moveTo(p0.x * w, p0.y * h)
                if (s.points.size == 1) {
                    path.lineTo(p0.x * w + 1f, p0.y * h + 1f)
                } else {
                    for (i in 1 until s.points.size) {
                        path.lineTo(s.points[i].x * w, s.points[i].y * h)
                    }
                }
                canvas.drawPath(path, solidPaint)
            }
        }

        // 3. Apply free rectangular crop
        val leftPx = (cropNorm.left * w).toInt().coerceIn(0, w - 1)
        val topPx = (cropNorm.top * h).toInt().coerceIn(0, h - 1)
        val rightPx = (cropNorm.right * w).toInt().coerceIn(leftPx + 1, w)
        val bottomPx = (cropNorm.bottom * h).toInt().coerceIn(topPx + 1, h)
        val cropped = if (leftPx > 0 || topPx > 0 || rightPx < w || bottomPx < h) {
            val c = Bitmap.createBitmap(mutable, leftPx, topPx, rightPx - leftPx, bottomPx - topPx)
            mutable.recycle()
            c
        } else {
            mutable
        }

        // 4. Apply watermark on the cropped final canvas
        if (watermarkText.isNotBlank()) {
            val wmCanvas = Canvas(cropped)
            WatermarkHelper.drawTiledWatermark(wmCanvas, cropped.width, cropped.height, watermarkText, watermarkAlpha)
        }
        return cropped
    }
}

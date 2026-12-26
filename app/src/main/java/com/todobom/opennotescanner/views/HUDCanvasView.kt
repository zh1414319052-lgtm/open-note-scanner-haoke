package com.todobom.opennotescanner.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.shapes.Shape
import android.util.AttributeSet
import android.view.View

/**
 * Draw detected document quadrilateral (Style B Swiss Pine lines + crisp white/pine circular corner nodes)
 * and optional guide shapes on a transparent HUD overlay. Zero allocations in onDraw().
 */
class HUDCanvasView : View {
    @Volatile
    private var detectedShape: HUDShape? = null

    @Volatile
    private var detectedQuadNorm: FloatArray? = null

    @Volatile
    private var documentBoxShape: HUDShape? = null

    private val density = resources.displayMetrics.density
    private val quadPath = Path()
    private val nodeRadius = 6f * density

    private val swissFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(26, 27, 107, 80) // rgba(27,107,80,0.10)
    }
    private val swissStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeJoin = Paint.Join.ROUND
        color = Color.rgb(27, 107, 80) // #1B6B50
    }
    private val nodeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val nodeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        color = Color.rgb(27, 107, 80)
    }

    constructor(context: Context?) : super(context)
    constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs)
    constructor(context: Context?, attrs: AttributeSet?, defStyle: Int) : super(context, attrs, defStyle)

    inner class HUDShape(val shape: Shape, private val mPaint: Paint, private val mBorder: Paint?) {
        fun draw(canvas: Canvas) {
            shape.draw(canvas, mPaint)
            mBorder?.let { shape.draw(canvas, it) }
        }

        init {
            mBorder?.style = Paint.Style.STROKE
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val contentWidth = (width - paddingLeft - paddingRight).toFloat()
        val contentHeight = (height - paddingTop - paddingBottom).toFloat()
        if (contentWidth <= 0f || contentHeight <= 0f) return

        documentBoxShape?.let { box ->
            box.shape.resize(contentWidth, contentHeight)
            box.draw(canvas)
        }

        val norm = detectedQuadNorm
        if (norm != null && norm.size == 8) {
            val x0 = paddingLeft + norm[0] * contentWidth
            val y0 = paddingTop + norm[1] * contentHeight
            val x1 = paddingLeft + norm[2] * contentWidth
            val y1 = paddingTop + norm[3] * contentHeight
            val x2 = paddingLeft + norm[4] * contentWidth
            val y2 = paddingTop + norm[5] * contentHeight
            val x3 = paddingLeft + norm[6] * contentWidth
            val y3 = paddingTop + norm[7] * contentHeight

            quadPath.reset()
            quadPath.moveTo(x0, y0)
            quadPath.lineTo(x1, y1)
            quadPath.lineTo(x2, y2)
            quadPath.lineTo(x3, y3)
            quadPath.close()

            canvas.drawPath(quadPath, swissFillPaint)
            canvas.drawPath(quadPath, swissStrokePaint)

            // 4 Swiss circular anchor nodes (white fill + Pine Green border)
            canvas.drawCircle(x0, y0, nodeRadius, nodeFillPaint)
            canvas.drawCircle(x0, y0, nodeRadius, nodeBorderPaint)
            canvas.drawCircle(x1, y1, nodeRadius, nodeFillPaint)
            canvas.drawCircle(x1, y1, nodeRadius, nodeBorderPaint)
            canvas.drawCircle(x2, y2, nodeRadius, nodeFillPaint)
            canvas.drawCircle(x2, y2, nodeRadius, nodeBorderPaint)
            canvas.drawCircle(x3, y3, nodeRadius, nodeFillPaint)
            canvas.drawCircle(x3, y3, nodeRadius, nodeBorderPaint)
            return
        }

        detectedShape?.let { detected ->
            detected.shape.resize(contentWidth, contentHeight)
            detected.draw(canvas)
        }
    }

    fun setDetectedQuadNormalized(coords: FloatArray) {
        if (coords.size == 8) {
            detectedQuadNorm = coords.copyOf()
            detectedShape = null
        }
    }

    fun setDetectedShape(shape: Shape, paint: Paint, border: Paint?) {
        detectedQuadNorm = null
        detectedShape = HUDShape(shape, paint, border)
    }

    fun setDocumentBoxShape(shape: Shape?, paint: Paint?, border: Paint?) {
        if (shape == null || paint == null) {
            documentBoxShape = null
            return
        }
        documentBoxShape = HUDShape(shape, paint, border)
    }

    fun clear() {
        detectedQuadNorm = null
        detectedShape = null
    }
}

package com.todobom.opennotescanner.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.todobom.opennotescanner.R

/**
 * Hardware-composited rounded corner mask & subtle 3x3 Swiss composition grid placed above SurfaceView.
 * Guarantees crisp anti-aliased 22dp rounded viewfinder corners on Android API 21..35 without SurfaceView
 * square-corner bleed, with zero per-frame allocations in onDraw().
 */
class ViewfinderCornerMaskView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val cornerRadius = 22f * density
    private val maskPath = Path()
    private val innerRect = RectF()

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.swiss_bg)
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = ContextCompat.getColor(context, R.color.swiss_viewfinder_border)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.75f * density
        color = Color.argb(56, 255, 255, 255)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPaths(w.toFloat(), h.toFloat())
    }

    private fun rebuildPaths(w: Float, h: Float) {
        maskPath.reset()
        if (w <= 0f || h <= 0f) return
        val halfStroke = borderPaint.strokeWidth * 0.5f
        innerRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        maskPath.addRect(0f, 0f, w, h, Path.Direction.CW)
        maskPath.addRoundRect(innerRect, cornerRadius, cornerRadius, Path.Direction.CW)
        maskPath.fillType = Path.FillType.EVEN_ODD
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Ultra-subtle 3x3 Swiss studio composition lines
        val x1 = w / 3f
        val x2 = w * 2f / 3f
        val y1 = h / 3f
        val y2 = h * 2f / 3f
        canvas.drawLine(x1, 0f, x1, h, gridPaint)
        canvas.drawLine(x2, 0f, x2, h, gridPaint)
        canvas.drawLine(0f, y1, w, y1, gridPaint)
        canvas.drawLine(0f, y2, w, y2, gridPaint)

        // Outer corner fillets in Swiss Porcelain bg + crisp hairline rounded frame
        canvas.drawPath(maskPath, maskPaint)
        canvas.drawRoundRect(innerRect, cornerRadius, cornerRadius, borderPaint)
    }
}

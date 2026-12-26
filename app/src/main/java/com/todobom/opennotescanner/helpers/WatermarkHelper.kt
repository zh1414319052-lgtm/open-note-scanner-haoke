package com.todobom.opennotescanner.helpers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min

object WatermarkHelper {

    @JvmStatic
    fun drawTiledWatermark(
        canvas: Canvas,
        width: Int,
        height: Int,
        rawText: String?,
        alphaFraction: Float = 0.24f,
        angleDeg: Float = -28f
    ) {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty() || width <= 0 || height <= 0) return

        val shortEdge = min(width, height).toFloat()
        val textSize = (shortEdge * 0.036f).coerceIn(18f, 96f)
        val alphaInt = (alphaFraction.coerceIn(0.05f, 0.85f) * 255f).toInt()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(alphaInt, 60, 72, 66)
            this.textSize = textSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val textWidth = max(paint.measureText(text), textSize * 3f)
        val stepX = textWidth + textSize * 2.6f
        val stepY = textSize * 4.4f
        val diag = max(width, height).toFloat() * 1.6f

        val save = canvas.save()
        try {
            canvas.translate(width * 0.5f, height * 0.5f)
            canvas.rotate(angleDeg)
            var row = 0
            var y = -diag
            while (y <= diag) {
                val rowOffset = if (row % 2 == 0) 0f else stepX * 0.5f
                var x = -diag - rowOffset
                while (x <= diag) {
                    canvas.drawText(text, x, y, paint)
                    x += stepX
                }
                y += stepY
                row++
            }
        } finally {
            canvas.restoreToCount(save)
        }
    }

    /**
     * Composites front and back ID card bitmaps onto a crisp 200-DPI standard A4 sheet (1654x2339),
     * oriented horizontally with physical ID-1 aspect ratio (85.6:54.0) and optional anti-theft watermark.
     */
    @JvmStatic
    fun composeIdCardA4Bitmap(
        frontSource: Bitmap,
        backSource: Bitmap,
        filterMode: ScanFilterMode,
        watermarkText: String?,
        watermarkAlpha: Float = 0.24f
    ): Bitmap {
        val a4W = 1654
        val a4H = 2339
        val out = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val frontCard = prepareHorizontalCard(frontSource, filterMode)
        val backCard = prepareHorizontalCard(backSource, filterMode)
        try {
            // Standard ID-1 card (85.6 x 54 mm) scaled nicely on A4 (210 x 297 mm) at ~1:1.15 legibility
            val cardW = (a4W * 0.48f)
            val cardH = cardW * (54.0f / 85.6f)
            val left = (a4W - cardW) * 0.5f
            val topFront = a4H * 0.16f
            val topBack = a4H * 0.54f

            val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(212, 218, 214)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }

            val frontRect = RectF(left, topFront, left + cardW, topFront + cardH)
            val backRect = RectF(left, topBack, left + cardW, topBack + cardH)

            drawFitCropCard(canvas, frontCard, frontRect, drawPaint)
            canvas.drawRect(frontRect, borderPaint)

            drawFitCropCard(canvas, backCard, backRect, drawPaint)
            canvas.drawRect(backRect, borderPaint)

            if (!watermarkText.isNullOrBlank()) {
                drawTiledWatermark(canvas, a4W, a4H, watermarkText, watermarkAlpha)
            }
        } finally {
            if (frontCard !== frontSource) frontCard.recycle()
            if (backCard !== backSource) backCard.recycle()
        }
        return out
    }

    private fun prepareHorizontalCard(src: Bitmap, filterMode: ScanFilterMode): Bitmap {
        val landscape = if (src.height > src.width) {
            val m = Matrix().apply { postRotate(90f) }
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        } else {
            src
        }
        if (filterMode == ScanFilterMode.ORIGINAL || !DocumentEnhanceEngine.ensureOpenCvLoaded()) {
            return landscape
        }
        val bgr = DocumentEnhanceEngine.bitmapToBgrMat(landscape)
        val filtered = try {
            DocumentEnhanceEngine.applyFilter(bgr, filterMode, 0f, 1f)
        } finally {
            bgr.release()
            if (landscape !== src) landscape.recycle()
        }
        return try {
            DocumentEnhanceEngine.bgrMatToBitmap(filtered)
        } finally {
            filtered.release()
        }
    }

    private fun drawFitCropCard(canvas: Canvas, bmp: Bitmap, dst: RectF, paint: Paint) {
        val srcRatio = bmp.width.toFloat() / max(1, bmp.height).toFloat()
        val dstRatio = dst.width() / max(1f, dst.height())
        val srcRect = if (srcRatio > dstRatio) {
            val targetW = (bmp.height * dstRatio).toInt().coerceAtMost(bmp.width)
            val offsetX = (bmp.width - targetW) / 2
            Rect(offsetX, 0, offsetX + targetW, bmp.height)
        } else {
            val targetH = (bmp.width / dstRatio).toInt().coerceAtMost(bmp.height)
            val offsetY = (bmp.height - targetH) / 2
            Rect(0, offsetY, bmp.width, offsetY + targetH)
        }
        canvas.drawBitmap(bmp, srcRect, dst, paint)
    }
}

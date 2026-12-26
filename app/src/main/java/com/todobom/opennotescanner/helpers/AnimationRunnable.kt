package com.todobom.opennotescanner.helpers

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import android.widget.ImageView
import com.todobom.opennotescanner.OpenNoteScannerActivity
import com.todobom.opennotescanner.R
import org.opencv.core.Point
import org.opencv.core.Size
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

class AnimationRunnable(
    private val activity: OpenNoteScannerActivity,
    private val documentUri: Uri,
    document: ScannedDocument,
    private val preDecodedBitmap: Bitmap?
) : Runnable {
    private val previewPoints: Array<Point>? = if (document.quadrilateral != null) document.previewPoints else null
    private val previewSize: Size? = if (document.quadrilateral != null) document.previewSize else null
    private var bitmap: Bitmap? = preDecodedBitmap

    override fun run() {
        if (activity.isFinishing || activity.isDestroyed) {
            bitmap?.recycle()
            bitmap = null
            return
        }
        val imageView = activity.findViewById<ImageView>(R.id.scannedAnimation) ?: run {
            bitmap?.recycle()
            bitmap = null
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) {
            bitmap?.recycle()
            bitmap = null
            return
        }

        val parentView = imageView.parent as? View ?: activity.window.decorView
        val width = parentView.width.takeIf { it > 0 } ?: 1080
        val height = parentView.height.takeIf { it > 0 } ?: 1400

        val params = imageView.layoutParams as? ViewGroup.MarginLayoutParams ?: run {
            bitmap?.recycle()
            bitmap = null
            return
        }
        val prevPoints = previewPoints
        val prevSize = previewSize

        if (prevPoints != null && prevSize != null && prevSize.width > 0 && prevSize.height > 0) {
            val documentLeftHeight = hipotenuse(prevPoints[0], prevPoints[1])
            val documentBottomWidth = hipotenuse(prevPoints[1], prevPoints[2])
            val documentRightHeight = hipotenuse(prevPoints[2], prevPoints[3])
            val documentTopWidth = hipotenuse(prevPoints[3], prevPoints[0])
            val documentWidth = max(documentTopWidth, documentBottomWidth)
            val documentHeight = max(documentLeftHeight, documentRightHeight)

            val xRatio = width / prevSize.height
            val yRatio = height / prevSize.width
            params.topMargin = (prevPoints[3].x * yRatio).toInt().coerceIn(0, height)
            params.leftMargin = ((prevSize.height - prevPoints[3].y) * xRatio).toInt().coerceIn(0, width)
            params.width = max(1, (documentWidth * xRatio).toInt())
            params.height = max(1, (documentHeight * yRatio).toInt())
        } else {
            params.topMargin = height / 4
            params.leftMargin = width / 4
            params.width = max(1, width / 2)
            params.height = max(1, height / 2)
        }
        imageView.layoutParams = params

        val bmp = bitmap ?: return
        imageView.setImageBitmap(bmp)
        imageView.visibility = View.VISIBLE

        // Fly smoothly toward the top-right Swiss Gallery counter button
        val targetDeltaX = (width - params.leftMargin - (params.width * 0.25f))
        val targetDeltaY = (-params.topMargin).toFloat()
        val translateAnimation = TranslateAnimation(
            Animation.ABSOLUTE, 0f, Animation.ABSOLUTE, targetDeltaX,
            Animation.ABSOLUTE, 0f, Animation.ABSOLUTE, targetDeltaY
        )
        val scaleAnimation = ScaleAnimation(1f, 0.12f, 1f, 0.12f)
        val animationSet = AnimationSet(true).apply {
            addAnimation(scaleAnimation)
            addAnimation(translateAnimation)
            duration = 360L
            interpolator = AccelerateInterpolator()
            setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation) {}
                override fun onAnimationEnd(animation: Animation) {
                    imageView.visibility = View.INVISIBLE
                    imageView.setImageBitmap(null)
                    bitmap?.recycle()
                    bitmap = null
                }

                override fun onAnimationRepeat(animation: Animation) {}
            })
        }
        imageView.startAnimation(animationSet)
    }

    companion object {
        @JvmStatic
        fun hipotenuse(a: Point, b: Point): Double {
            return sqrt((a.x - b.x).pow(2.0) + (a.y - b.y).pow(2.0))
        }
    }
}

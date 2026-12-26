package com.todobom.opennotescanner.helpers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils as CvUtils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class ScanFilterMode(val prefValue: String) {
    SHADOW_FREE("shadow_free"),
    GRAYSCALE("grayscale"),
    BW_DOCUMENT("bw_document"),
    COLOR_VIVID("color_vivid"),
    ORIGINAL("original");

    companion object {
        @JvmStatic
        fun fromPrefValue(value: String?): ScanFilterMode {
            return entries.firstOrNull { it.prefValue == value } ?: SHADOW_FREE
        }
    }
}

object DocumentEnhanceEngine {
    private const val TAG = "DocumentEnhanceEngine"

    @Volatile
    private var cvReady = false

    @JvmStatic
    fun ensureOpenCvLoaded(): Boolean {
        if (cvReady) return true
        synchronized(this) {
            if (!cvReady) {
                cvReady = OpenCVLoader.initLocal()
            }
            return cvReady
        }
    }

    @JvmStatic
    fun defaultMarginCorners(): FloatArray {
        return floatArrayOf(
            0.06f, 0.06f,
            0.94f, 0.06f,
            0.94f, 0.94f,
            0.06f, 0.94f
        )
    }

    @JvmStatic
    fun fullFrameCorners(): FloatArray {
        return floatArrayOf(
            0f, 0f,
            1f, 0f,
            1f, 1f,
            0f, 1f
        )
    }

    @JvmStatic
    fun isFullFrame(corners01: FloatArray): Boolean {
        if (corners01.size < 8) return true
        val eps = 0.008f
        return corners01[0] <= eps && corners01[1] <= eps &&
            corners01[2] >= 1f - eps && corners01[3] <= eps &&
            corners01[4] >= 1f - eps && corners01[5] >= 1f - eps &&
            corners01[6] <= eps && corners01[7] >= 1f - eps
    }

    /**
     * Detects the dominant 4-corner document quadrilateral and returns normalized [0..1]
     * coordinates ordered as [tlX, tlY, trX, trY, brX, brY, blX, blY].
     */
    @JvmStatic
    fun detectNormalizedCorners(srcBgr: Mat): FloatArray {
        if (srcBgr.empty() || srcBgr.width() < 20 || srcBgr.height() < 20) {
            return defaultMarginCorners()
        }
        val maxDim = max(srcBgr.width(), srcBgr.height()).toDouble()
        val scale = if (maxDim > 640.0) 640.0 / maxDim else 1.0
        val w = max(1, (srcBgr.width() * scale).toInt())
        val h = max(1, (srcBgr.height() * scale).toInt())
        val resized = Mat()
        val gray = Mat()
        val blurred = Mat()
        val edged = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Imgproc.resize(srcBgr, resized, Size(w.toDouble(), h.toDouble()))
            if (resized.channels() >= 3) {
                Imgproc.cvtColor(
                    resized,
                    gray,
                    if (resized.channels() == 4) Imgproc.COLOR_BGRA2GRAY else Imgproc.COLOR_BGR2GRAY
                )
            } else {
                resized.copyTo(gray)
            }
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(blurred, edged, 50.0, 160.0)
            Imgproc.dilate(edged, edged, kernel)
            Imgproc.findContours(edged, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            contours.sortByDescending { Imgproc.contourArea(it) }

            val imageArea = w.toDouble() * h.toDouble()
            val minArea = imageArea * 0.12

            for (c in contours.take(12)) {
                val area = Imgproc.contourArea(c)
                if (area < minArea) break
                val c2f = MatOfPoint2f(*c.toArray())
                val approx = MatOfPoint2f()
                try {
                    val peri = Imgproc.arcLength(c2f, true)
                    Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true)
                    val pts = approx.toArray()
                    if (pts.size == 4 && Imgproc.isContourConvex(MatOfPoint(*pts))) {
                        val sorted = sortFourPoints(pts)
                        return floatArrayOf(
                            (sorted[0].x / w).toFloat().coerceIn(0f, 1f),
                            (sorted[0].y / h).toFloat().coerceIn(0f, 1f),
                            (sorted[1].x / w).toFloat().coerceIn(0f, 1f),
                            (sorted[1].y / h).toFloat().coerceIn(0f, 1f),
                            (sorted[2].x / w).toFloat().coerceIn(0f, 1f),
                            (sorted[2].y / h).toFloat().coerceIn(0f, 1f),
                            (sorted[3].x / w).toFloat().coerceIn(0f, 1f),
                            (sorted[3].y / h).toFloat().coerceIn(0f, 1f)
                        )
                    }
                } finally {
                    c2f.release()
                    approx.release()
                }
            }
            return defaultMarginCorners()
        } catch (e: Exception) {
            Log.w(TAG, "Corner detection fallback", e)
            return defaultMarginCorners()
        } finally {
            contours.forEach { it.release() }
            hierarchy.release()
            kernel.release()
            edged.release()
            blurred.release()
            gray.release()
            resized.release()
        }
    }

    @JvmStatic
    fun sortFourPoints(pts: Array<Point>): Array<Point> {
        val list = pts.toList()
        val tl = list.minBy { it.x + it.y }
        val br = list.maxBy { it.x + it.y }
        val tr = list.minBy { it.y - it.x }
        val bl = list.maxBy { it.y - it.x }
        return arrayOf(tl, tr, br, bl)
    }

    /**
     * Performs 4-point perspective correction using normalized [0..1] corners.
     * Caller owns and must release the returned Mat.
     */
    @JvmStatic
    fun warpPerspectiveNormalized(srcBgr: Mat, corners01: FloatArray): Mat {
        if (srcBgr.empty() || corners01.size < 8 || isFullFrame(corners01)) {
            val copy = Mat()
            srcBgr.copyTo(copy)
            return copy
        }
        val w = srcBgr.width().toDouble()
        val h = srcBgr.height().toDouble()
        val tl = Point(corners01[0].coerceIn(0f, 1f) * w, corners01[1].coerceIn(0f, 1f) * h)
        val tr = Point(corners01[2].coerceIn(0f, 1f) * w, corners01[3].coerceIn(0f, 1f) * h)
        val br = Point(corners01[4].coerceIn(0f, 1f) * w, corners01[5].coerceIn(0f, 1f) * h)
        val bl = Point(corners01[6].coerceIn(0f, 1f) * w, corners01[7].coerceIn(0f, 1f) * h)

        val dw = max(hypot(br.x - bl.x, br.y - bl.y), hypot(tr.x - tl.x, tr.y - tl.y))
        val dh = max(hypot(tr.x - br.x, tr.y - br.y), hypot(tl.x - bl.x, tl.y - bl.y))
        val outW = max(16, dw.toInt())
        val outH = max(16, dh.toInt())

        val out = Mat(outH, outW, srcBgr.type())
        val srcMat = Mat(4, 1, CvType.CV_32FC2)
        val dstMat = Mat(4, 1, CvType.CV_32FC2)
        var transform: Mat? = null
        try {
            srcMat.put(0, 0, tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y)
            dstMat.put(0, 0, 0.0, 0.0, outW.toDouble(), 0.0, outW.toDouble(), outH.toDouble(), 0.0, outH.toDouble())
            transform = Imgproc.getPerspectiveTransform(srcMat, dstMat)
            Imgproc.warpPerspective(srcBgr, out, transform, Size(outW.toDouble(), outH.toDouble()))
        } finally {
            srcMat.release()
            dstMat.release()
            transform?.release()
        }
        return out
    }

    /**
     * Applies one of the 5 offline document enhancement presets plus optional brightness/contrast tweaks.
     * Caller owns and must release the returned BGR Mat (CV_8UC3).
     */
    @JvmStatic
    fun applyFilter(
        srcInput: Mat,
        mode: ScanFilterMode,
        brightnessDelta: Float = 0f,
        contrastScale: Float = 1f
    ): Mat {
        val bgr = Mat()
        try {
            when (srcInput.channels()) {
                4 -> Imgproc.cvtColor(srcInput, bgr, Imgproc.COLOR_BGRA2BGR)
                1 -> Imgproc.cvtColor(srcInput, bgr, Imgproc.COLOR_GRAY2BGR)
                else -> srcInput.copyTo(bgr)
            }

            val result = when (mode) {
                ScanFilterMode.ORIGINAL -> {
                    val out = Mat()
                    bgr.copyTo(out)
                    out
                }
                ScanFilterMode.SHADOW_FREE -> applyShadowFree(bgr)
                ScanFilterMode.GRAYSCALE -> applySoftGrayscale(bgr)
                ScanFilterMode.BW_DOCUMENT -> applyCrispBw(bgr)
                ScanFilterMode.COLOR_VIVID -> applyColorVivid(bgr)
            }

            if (brightnessDelta != 0f || contrastScale != 1f) {
                result.convertTo(result, -1, contrastScale.toDouble(), brightnessDelta.toDouble())
            }
            return result
        } finally {
            bgr.release()
        }
    }

    /**
     * Morphological background illumination normalization: cleanly removes hand/lamp shadows
     * while preserving text sharpness and colored stamps/highlights.
     */
    private fun applyShadowFree(srcBgr: Mat): Mat {
        val channels = ArrayList<Mat>(3)
        Core.split(srcBgr, channels)
        val normalizedChannels = ArrayList<Mat>(3)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
        try {
            val maxDim = max(srcBgr.width(), srcBgr.height()).toDouble()
            val smallScale = if (maxDim > 420.0) 420.0 / maxDim else 1.0
            val sw = max(16, (srcBgr.width() * smallScale).toInt())
            val sh = max(16, (srcBgr.height() * smallScale).toInt())

            for (ch in channels) {
                val small = Mat()
                val dilated = Mat()
                val bgSmall = Mat()
                val bgFull = Mat()
                val diff = Mat()
                val norm = Mat()
                try {
                    Imgproc.resize(ch, small, Size(sw.toDouble(), sh.toDouble()))
                    Imgproc.dilate(small, dilated, kernel)
                    Imgproc.medianBlur(dilated, bgSmall, 21)
                    Imgproc.resize(bgSmall, bgFull, ch.size())
                    // Prevent division by zero
                    Core.max(bgFull, Scalar(1.0), bgFull)
                    Core.divide(ch, bgFull, diff, 255.0)
                    // Gentle contrast stretch so paper reads crisp white without crushing strokes
                    diff.convertTo(norm, CvType.CV_8UC1, 1.12, -16.0)
                    normalizedChannels.add(norm)
                } finally {
                    small.release()
                    dilated.release()
                    bgSmall.release()
                    bgFull.release()
                    diff.release()
                }
            }
            val merged = Mat()
            Core.merge(normalizedChannels, merged)
            return merged
        } finally {
            kernel.release()
            channels.forEach { it.release() }
            normalizedChannels.forEach { it.release() }
        }
    }

    private fun applySoftGrayscale(srcBgr: Mat): Mat {
        val shadowFree = applyShadowFree(srcBgr)
        val gray = Mat()
        val claheOut = Mat()
        val bgrOut = Mat()
        try {
            Imgproc.cvtColor(shadowFree, gray, Imgproc.COLOR_BGR2GRAY)
            val clahe = Imgproc.createCLAHE(2.0, Size(8.0, 8.0))
            clahe.apply(gray, claheOut)
            Imgproc.cvtColor(claheOut, bgrOut, Imgproc.COLOR_GRAY2BGR)
            return bgrOut
        } finally {
            shadowFree.release()
            gray.release()
            claheOut.release()
        }
    }

    private fun applyCrispBw(srcBgr: Mat): Mat {
        val shadowFree = applyShadowFree(srcBgr)
        val gray = Mat()
        val bw = Mat()
        val bgrOut = Mat()
        try {
            Imgproc.cvtColor(shadowFree, gray, Imgproc.COLOR_BGR2GRAY)
            Imgproc.GaussianBlur(gray, gray, Size(3.0, 3.0), 0.0)
            val blockSize = (min(gray.width(), gray.height()) / 24).coerceIn(15, 51).let {
                if (it % 2 == 0) it + 1 else it
            }
            Imgproc.adaptiveThreshold(
                gray,
                bw,
                255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY,
                blockSize,
                11.0
            )
            Imgproc.cvtColor(bw, bgrOut, Imgproc.COLOR_GRAY2BGR)
            return bgrOut
        } finally {
            shadowFree.release()
            gray.release()
            bw.release()
        }
    }

    private fun applyColorVivid(srcBgr: Mat): Mat {
        val shadowFree = applyShadowFree(srcBgr)
        val hsv = Mat()
        val hsvChannels = ArrayList<Mat>(3)
        val vivid = Mat()
        try {
            Imgproc.cvtColor(shadowFree, hsv, Imgproc.COLOR_BGR2HSV)
            Core.split(hsv, hsvChannels)
            // Boost saturation moderately so red seals and highlighter marks pop clearly.
            hsvChannels[1].convertTo(hsvChannels[1], -1, 1.28, 0.0)
            Core.merge(hsvChannels, hsv)
            Imgproc.cvtColor(hsv, vivid, Imgproc.COLOR_HSV2BGR)
            vivid.convertTo(vivid, -1, 1.08, -8.0)
            return vivid
        } finally {
            shadowFree.release()
            hsv.release()
            hsvChannels.forEach { it.release() }
        }
    }

    @JvmStatic
    fun decodeUriToUprightBitmap(context: Context, uri: Uri, maxEdge: Int = 0): Bitmap? {
        return try {
            var orientation = ExifInterface.ORIENTATION_NORMAL
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    orientation = ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            } catch (_: Exception) {
            }

            val opts = BitmapFactory.Options()
            if (maxEdge > 0) {
                opts.inJustDecodeBounds = true
                val boundsStream = context.contentResolver.openInputStream(uri) ?: return null
                boundsStream.use { input ->
                    BitmapFactory.decodeStream(input, null, opts)
                }
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
                opts.inSampleSize = computePowerOfTwoSample(opts.outWidth, opts.outHeight, maxEdge)
                opts.inJustDecodeBounds = false
            }
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888

            val decodeStream = context.contentResolver.openInputStream(uri) ?: return null
            val raw = decodeStream.use { input ->
                BitmapFactory.decodeStream(input, null, opts)
            } ?: return null

            val upright = applyExifOrientation(raw, orientation)
            if (maxEdge > 0 && max(upright.width, upright.height) > maxEdge) {
                val ratio = maxEdge.toFloat() / max(upright.width, upright.height).toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    upright,
                    max(1, (upright.width * ratio).toInt()),
                    max(1, (upright.height * ratio).toInt()),
                    true
                )
                if (scaled !== upright) upright.recycle()
                scaled
            } else {
                upright
            }
        } catch (e: Exception) {
            Log.e(TAG, "decodeUriToUprightBitmap failed for $uri", e)
            null
        }
    }

    @JvmStatic
    fun decodeFileToUprightBitmap(file: File, maxEdge: Int = 0): Bitmap? {
        return try {
            var orientation = ExifInterface.ORIENTATION_NORMAL
            try {
                orientation = ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {
            }
            val opts = BitmapFactory.Options()
            if (maxEdge > 0) {
                opts.inJustDecodeBounds = true
                BitmapFactory.decodeFile(file.absolutePath, opts)
                opts.inSampleSize = computePowerOfTwoSample(opts.outWidth, opts.outHeight, maxEdge)
                opts.inJustDecodeBounds = false
            }
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            applyExifOrientation(raw, orientation)
        } catch (e: Exception) {
            Log.e(TAG, "decodeFileToUprightBitmap failed for $file", e)
            null
        }
    }

    @JvmStatic
    fun bitmapToBgrMat(bitmap: Bitmap): Mat {
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val rgba = Mat()
        val bgr = Mat()
        try {
            CvUtils.bitmapToMat(argb, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            return bgr
        } finally {
            rgba.release()
            if (argb !== bitmap) argb.recycle()
        }
    }

    @JvmStatic
    fun bgrMatToBitmap(bgr: Mat): Bitmap {
        val rgba = Mat()
        try {
            when (bgr.channels()) {
                1 -> Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_GRAY2RGBA)
                4 -> Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGRA2RGBA)
                else -> Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGR2RGBA)
            }
            val bmp = Bitmap.createBitmap(rgba.width(), rgba.height(), Bitmap.Config.ARGB_8888)
            CvUtils.matToBitmap(rgba, bmp)
            return bmp
        } finally {
            rgba.release()
        }
    }

    @JvmStatic
    fun encodeBgrMat(bgr: Mat, isPng: Boolean, jpegQuality: Int = 92): ByteArray? {
        val encoded = MatOfByte()
        val params = if (isPng) {
            MatOfInt(Imgcodecs.IMWRITE_PNG_COMPRESSION, 3)
        } else {
            MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, jpegQuality.coerceIn(40, 100))
        }
        return try {
            val ok = Imgcodecs.imencode(if (isPng) ".png" else ".jpg", bgr, encoded, params)
            if (ok) encoded.toArray() else null
        } finally {
            encoded.release()
            params.release()
        }
    }

    private fun computePowerOfTwoSample(w: Int, h: Int, maxEdge: Int): Int {
        var sample = 1
        var curMax = max(w, h)
        while (curMax / 2 >= maxEdge) {
            curMax /= 2
            sample *= 2
        }
        return sample
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}

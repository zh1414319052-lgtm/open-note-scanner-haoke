package com.todobom.opennotescanner.helpers

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.todobom.opennotescanner.OpenNoteScannerActivity
import java.util.regex.Pattern
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import kotlin.math.max
import kotlin.math.roundToInt

class Utils(private val _context: Context) {

    val scanItems: ArrayList<ScanItem>
        get() = StorageHelper.queryScannedImages(_context)

    companion object {
        private const val TAG = "OpenNoteScanner-Utils"

        @JvmStatic
        val maxTextureSize: Int
            get() {
                val defaultMax = 2048
                return try {
                    val egl = EGLContext.getEGL() as EGL10
                    val display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
                    val version = IntArray(2)
                    egl.eglInitialize(display, version)
                    val totalConfigurations = IntArray(1)
                    egl.eglGetConfigs(display, null, 0, totalConfigurations)
                    val configurationsList = arrayOfNulls<EGLConfig>(totalConfigurations[0])
                    egl.eglGetConfigs(display, configurationsList, totalConfigurations[0], totalConfigurations)
                    val textureSize = IntArray(1)
                    var maximumTextureSize = 0
                    for (i in 0 until totalConfigurations[0]) {
                        egl.eglGetConfigAttrib(display, configurationsList[i], EGL10.EGL_MAX_PBUFFER_WIDTH, textureSize)
                        if (maximumTextureSize < textureSize[0]) {
                            maximumTextureSize = textureSize[0]
                        }
                    }
                    egl.eglTerminate(display)
                    max(maximumTextureSize, defaultMax)
                } catch (_: Throwable) {
                    defaultMax
                }
            }

        @JvmStatic
        fun isMatch(s: String?, pattern: String?): Boolean {
            if (s == null || pattern == null) return false
            return try {
                val patt = Pattern.compile(pattern)
                patt.matcher(s).matches()
            } catch (_: RuntimeException) {
                false
            }
        }

        @JvmStatic
        fun parsePositiveFloat(value: String?): Float {
            if (value.isNullOrBlank()) return 0f
            val parsed = value.trim().toFloatOrNull() ?: return 0f
            return if (parsed.isFinite() && parsed > 0f) parsed else 0f
        }

        @JvmStatic
        fun decodeSampledBitmapFromUri(
            context: Context,
            uri: Uri,
            reqWidth: Int,
            reqHeight: Int
        ): Bitmap? {
            val safeW = max(reqWidth, 1)
            val safeH = max(reqHeight, 1)
            return try {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val boundsStream = context.contentResolver.openInputStream(uri) ?: return null
                boundsStream.use { input ->
                    BitmapFactory.decodeStream(input, null, options)
                }
                if (options.outWidth <= 0 || options.outHeight <= 0) return null

                options.inSampleSize = calculateInSampleSize(options, safeW, safeH)
                options.inJustDecodeBounds = false

                val decodeStream = context.contentResolver.openInputStream(uri) ?: return null
                decodeStream.use { input ->
                    BitmapFactory.decodeStream(input, null, options)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed decoding sampled bitmap for $uri", e)
                null
            }
        }

        fun calculateInSampleSize(
            options: BitmapFactory.Options,
            reqWidth: Int,
            reqHeight: Int
        ): Int {
            val height = options.outHeight
            val width = options.outWidth
            var inSampleSize = 1
            if (height > reqHeight || width > reqWidth) {
                val ratio = if (width > height) {
                    (height.toFloat() / reqHeight.toFloat()).roundToInt()
                } else {
                    (width.toFloat() / reqWidth.toFloat()).roundToInt()
                }
                inSampleSize = max(1, ratio)
            }
            return inSampleSize
        }

        @JvmStatic
        fun isPackageInstalled(context: Context, packageName: String): Boolean {
            return try {
                context.packageManager.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        @JvmStatic
        fun getDocumentArea(width: Int, height: Int, mainActivity: OpenNoteScannerActivity): IntArray {
            val documentArea = IntArray(4)

            // Attention: camera axes are swapped in portrait.
            val imageRatio = width.toFloat() / height.toFloat()
            val bottomPos: Int
            val topPos: Int
            val leftPos: Int
            val rightPos: Int

            val documentAspectRatio = mainActivity.mDocumentAspectRatio

            if (documentAspectRatio == 0.0) {
                throw IllegalStateException("do not use getDocumentArea without an aspect ratio")
            } else if (imageRatio >= documentAspectRatio) {
                val documentWidth = (height - height / 10).toFloat()
                val documentHeight = (documentWidth * documentAspectRatio).toFloat()

                topPos = height / 20
                bottomPos = height - topPos
                leftPos = ((width - documentHeight) / 2).toInt()
                rightPos = width - leftPos
            } else {
                val documentHeight = (width - width / 5).toFloat()
                val documentWidth = (documentHeight / documentAspectRatio).toFloat()

                leftPos = width / 10
                rightPos = width - leftPos
                topPos = ((height - documentWidth) / 2).toInt()
                bottomPos = height - topPos
            }

            documentArea[0] = leftPos
            documentArea[1] = topPos
            documentArea[2] = rightPos
            documentArea[3] = bottomPos
            return documentArea
        }

        @JvmStatic
        fun getHotArea(width: Int, height: Int, mainActivity: OpenNoteScannerActivity): IntArray {
            val documentAspectRatio = mainActivity.mDocumentAspectRatio

            if (documentAspectRatio == 0.0) {
                val hotArea = IntArray(4)
                val baseMeasure = height / 4
                hotArea[0] = width / 2 - baseMeasure
                hotArea[1] = baseMeasure
                hotArea[2] = width / 2 + baseMeasure
                hotArea[3] = height - baseMeasure
                return hotArea
            }

            val hotArea = getDocumentArea(width, height, mainActivity)
            val hotOffset = height / 10

            hotArea[0] += hotOffset
            hotArea[1] += hotOffset
            hotArea[2] -= hotOffset
            hotArea[3] -= hotOffset
            return hotArea
        }
    }
}

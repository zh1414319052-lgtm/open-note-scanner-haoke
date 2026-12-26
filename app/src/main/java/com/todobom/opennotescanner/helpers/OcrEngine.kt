package com.todobom.opennotescanner.helpers

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

enum class OcrLanguage(val tessCode: String) {
    MIXED_ZH_EN("chi_sim+eng"),
    ZH_ONLY("chi_sim"),
    EN_ONLY("eng")
}

data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val imageWidth: Int,
    val imageHeight: Int
)

data class OcrPageResult(
    val fullText: String,
    val lines: List<OcrLineBox>
)

/**
 * 100% offline Chinese + English OCR engine powered by Tesseract4Android (Apache-2.0)
 * and bundled tessdata_fast models (chi_sim + eng, Apache-2.0).
 */
object OcrEngine {
    private const val TAG = "OcrEngine"
    private val MODEL_FILES = arrayOf("chi_sim.traineddata", "eng.traineddata")
    private val initLock = Any()

    private fun ensureTessdataDir(context: Context): File {
        synchronized(initLock) {
            val baseDir = File(context.filesDir, "tesseract")
            val tessDir = File(baseDir, "tessdata")
            if (!tessDir.exists()) {
                tessDir.mkdirs()
            }
            for (name in MODEL_FILES) {
                val outFile = File(tessDir, name)
                val expectedSize = try {
                    context.assets.openFd("tessdata/$name").use { it.length }
                } catch (_: Exception) {
                    -1L
                }
                val needCopy = !outFile.isFile ||
                    outFile.length() == 0L ||
                    (expectedSize > 0L && outFile.length() != expectedSize)
                if (needCopy) {
                    val tmpFile = File(tessDir, "$name.tmp")
                    context.assets.open("tessdata/$name").use { input ->
                        FileOutputStream(tmpFile).use { out ->
                            input.copyTo(out)
                        }
                    }
                    if (outFile.exists()) outFile.delete()
                    tmpFile.renameTo(outFile)
                }
            }
            return baseDir
        }
    }

    @JvmStatic
    fun recognizeUri(context: Context, uri: Uri, language: OcrLanguage): OcrPageResult {
        val bmp = DocumentEnhanceEngine.decodeUriToUprightBitmap(context, uri, 2200)
            ?: return OcrPageResult("", emptyList())
        return try {
            recognizeBitmap(context, bmp, language)
        } finally {
            bmp.recycle()
        }
    }

    @JvmStatic
    fun recognizeBitmap(context: Context, sourceBitmap: Bitmap, language: OcrLanguage): OcrPageResult {
        var working = sourceBitmap
        var shouldRecycleWorking = false
        val maxDim = max(sourceBitmap.width, sourceBitmap.height)
        if (maxDim > 2200) {
            val scale = 2200f / maxDim.toFloat()
            working = Bitmap.createScaledBitmap(
                sourceBitmap,
                max(1, (sourceBitmap.width * scale).toInt()),
                max(1, (sourceBitmap.height * scale).toInt()),
                true
            )
            shouldRecycleWorking = (working !== sourceBitmap)
        } else if (sourceBitmap.config != Bitmap.Config.ARGB_8888) {
            working = sourceBitmap.copy(Bitmap.Config.ARGB_8888, false)
            shouldRecycleWorking = true
        }

        val tess = TessBaseAPI()
        return try {
            val dataDir = ensureTessdataDir(context)
            if (!tess.init(dataDir.absolutePath, language.tessCode)) {
                Log.e(TAG, "TessBaseAPI init failed for ${language.tessCode}")
                return OcrPageResult("", emptyList())
            }
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            tess.setImage(working)

            val fullText = (tess.utF8Text ?: "").trim()
            val lines = ArrayList<OcrLineBox>()
            val iterator = tess.resultIterator
            if (iterator != null) {
                try {
                    iterator.begin()
                    val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                    do {
                        val lineText = iterator.getUTF8Text(level)?.trim().orEmpty()
                        val box = iterator.getBoundingBox(level)
                        if (lineText.isNotEmpty() && box != null && box.size >= 4) {
                            lines.add(
                                OcrLineBox(
                                    text = lineText,
                                    left = box[0],
                                    top = box[1],
                                    right = box[2],
                                    bottom = box[3],
                                    imageWidth = working.width,
                                    imageHeight = working.height
                                )
                            )
                        }
                    } while (iterator.next(level))
                } finally {
                    iterator.delete()
                }
            }
            OcrPageResult(fullText, lines)
        } catch (e: Throwable) {
            Log.e(TAG, "Offline OCR failed", e)
            OcrPageResult("", emptyList())
        } finally {
            try {
                tess.recycle()
            } catch (_: Exception) {
            }
            if (shouldRecycleWorking && !working.isRecycled) {
                working.recycle()
            }
        }
    }
}

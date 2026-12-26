package com.todobom.opennotescanner.helpers

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.itextpdf.io.font.constants.StandardFonts
import com.itextpdf.io.image.ImageDataFactory
import com.itextpdf.kernel.font.PdfFont
import com.itextpdf.kernel.font.PdfFontFactory
import com.itextpdf.kernel.geom.PageSize
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfWriter
import com.itextpdf.kernel.pdf.canvas.PdfCanvas
import com.itextpdf.kernel.pdf.canvas.PdfCanvasConstants
import com.itextpdf.layout.Document
import com.itextpdf.layout.element.Image
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class PdfPageSizeMode {
    A4,
    ORIGINAL,
    LETTER
}

enum class PdfQualityPreset(val maxEdge: Int, val jpegQuality: Int) {
    HIGH(2800, 92),
    STANDARD(1800, 78),
    COMPACT(1240, 58)
}

data class PdfExportOptions(
    val customFileName: String? = null,
    val pageSizeMode: PdfPageSizeMode = PdfPageSizeMode.A4,
    val quality: PdfQualityPreset = PdfQualityPreset.STANDARD,
    val embedSearchableOcr: Boolean = false,
    val ocrLanguage: OcrLanguage = OcrLanguage.MIXED_ZH_EN
)

data class PdfExportResult(
    val uri: Uri,
    val displayName: String,
    val displayPath: String,
    val pageCount: Int,
    val searchableOcrEmbedded: Boolean = false
)

object PdfHelper {
    private const val TAG = "PdfHelper"

    @JvmStatic
    fun sanitizePdfBaseName(raw: String?): String {
        val defaultName = "PDF-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}"
        if (raw.isNullOrBlank()) return defaultName
        val stripped = raw.trim().removeSuffix(".pdf").removeSuffix(".PDF")
        val cleaned = StorageHelper.sanitizeTopicPrefix(stripped)
        return if (cleaned.isNullOrBlank()) defaultName else cleaned
    }

    @JvmStatic
    fun mergeImagesToPdf(
        context: Context,
        imageUris: List<Uri>,
        options: PdfExportOptions = PdfExportOptions(),
        onProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): PdfExportResult? {
        if (imageUris.isEmpty()) return null

        val folder = StorageHelper.getConfiguredFolderName(context)
        val displayName = "${sanitizePdfBaseName(options.customFileName)}.pdf"
        val displayPath = "${Environment.DIRECTORY_DOCUMENTS}/$folder/$displayName"

        val resolver = context.contentResolver
        var pdfUri: Uri? = null
        var preQFile: File? = null
        var outputStream: OutputStream? = null

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$folder"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                pdfUri = resolver.insert(collection, values)
                    ?: throw IOException("MediaStore insert for PDF returned null")
                outputStream = resolver.openOutputStream(pdfUri)
                    ?: throw IOException("Failed to open PDF output stream")
            } else {
                @Suppress("DEPRECATION")
                val docsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val targetDir = File(docsRoot, folder)
                if (!targetDir.exists() && !targetDir.mkdirs()) {
                    throw IOException("Failed to create PDF output directory: ${targetDir.absolutePath}")
                }
                preQFile = File(targetDir, displayName)
                pdfUri = Uri.fromFile(preQFile)
                outputStream = FileOutputStream(preQFile)
            }

            var pagesWritten = 0
            val total = imageUris.size

            outputStream.use { out ->
                val pdfWriter = PdfWriter(out)
                val pdfDocument = PdfDocument(pdfWriter)
                val document = Document(pdfDocument)
                document.setMargins(0f, 0f, 0f, 0f)

                val ocrFont: PdfFont? = if (options.embedSearchableOcr) {
                    createSearchableFont()
                } else {
                    null
                }

                try {
                    for ((index, imageUri) in imageUris.withIndex()) {
                        onProgress?.invoke(index + 1, total)

                        val bmp = DocumentEnhanceEngine.decodeUriToUprightBitmap(
                            context,
                            imageUri,
                            options.quality.maxEdge
                        ) ?: continue

                        try {
                            val jpegBytes = ByteArrayOutputStream().use { baos ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.jpegQuality, baos)
                                baos.toByteArray()
                            }
                            if (jpegBytes.isEmpty()) continue

                            val imageData = ImageDataFactory.create(jpegBytes)
                            val imgW = imageData.width
                            val imgH = imageData.height
                            val isLandscape = imgW > imgH

                            val pageSize = when (options.pageSizeMode) {
                                PdfPageSizeMode.ORIGINAL -> PageSize(imgW, imgH)
                                PdfPageSizeMode.A4 -> if (isLandscape) PageSize.A4.rotate() else PageSize.A4
                                PdfPageSizeMode.LETTER -> if (isLandscape) PageSize.LETTER.rotate() else PageSize.LETTER
                            }
                            val margin = if (options.pageSizeMode == PdfPageSizeMode.ORIGINAL) 0f else 18f
                            val availW = max(1f, pageSize.width - margin * 2f)
                            val availH = max(1f, pageSize.height - margin * 2f)
                            val scale = min(availW / imgW, availH / imgH)
                            val drawW = imgW * scale
                            val drawH = imgH * scale
                            val drawX = (pageSize.width - drawW) * 0.5f
                            val drawY = (pageSize.height - drawH) * 0.5f

                            val pdfPage = pdfDocument.addNewPage(pageSize)
                            pagesWritten++

                            val imageElement = Image(imageData)
                            imageElement.scaleAbsolute(drawW, drawH)
                            imageElement.setFixedPosition(pagesWritten, drawX, drawY)
                            document.add(imageElement)

                            // Dual-layer invisible searchable OCR text layer mapped to exact image coordinates
                            if (options.embedSearchableOcr && ocrFont != null) {
                                val ocrResult = OcrEngine.recognizeBitmap(context, bmp, options.ocrLanguage)
                                if (ocrResult.lines.isNotEmpty()) {
                                    drawInvisibleOcrLayer(
                                        pdfPage = pdfPage,
                                        font = ocrFont,
                                        lines = ocrResult.lines,
                                        drawX = drawX,
                                        drawY = drawY,
                                        drawW = drawW,
                                        drawH = drawH
                                    )
                                }
                            }
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                } finally {
                    document.close()
                }
            }

            if (pagesWritten == 0) {
                throw IOException("No readable images could be added to the PDF")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                pdfUri?.let { uri ->
                    val doneValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(uri, doneValues, null, null)
                }
            } else {
                preQFile?.let { file ->
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(file.absolutePath),
                        arrayOf("application/pdf"),
                        null
                    )
                }
            }

            val finalUri = pdfUri ?: return null
            return PdfExportResult(
                uri = finalUri,
                displayName = displayName,
                displayPath = displayPath,
                pageCount = pagesWritten,
                searchableOcrEmbedded = options.embedSearchableOcr
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export PDF", e)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                pdfUri?.let { uri ->
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Exception) {
                    }
                }
            } else {
                preQFile?.delete()
            }
            return null
        }
    }

    private fun createSearchableFont(): PdfFont? {
        return try {
            // Standard Adobe CJK CID font supported by com.itextpdf:font-asian (zero TTF bloat, full Chinese+English)
            PdfFontFactory.createFont("STSong-Light", "UniGB-UCS2-H")
        } catch (e: Exception) {
            Log.w(TAG, "CJK CID font unavailable, falling back to Helvetica", e)
            try {
                PdfFontFactory.createFont(StandardFonts.HELVETICA)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun drawInvisibleOcrLayer(
        pdfPage: com.itextpdf.kernel.pdf.PdfPage,
        font: PdfFont,
        lines: List<OcrLineBox>,
        drawX: Float,
        drawY: Float,
        drawW: Float,
        drawH: Float
    ) {
        val canvas = PdfCanvas(pdfPage)
        canvas.saveState()
        canvas.setTextRenderingMode(PdfCanvasConstants.TextRenderingMode.INVISIBLE)
        for (line in lines) {
            if (line.imageWidth <= 0 || line.imageHeight <= 0 || line.text.isBlank()) continue
            val scaleX = drawW / line.imageWidth.toFloat()
            val scaleY = drawH / line.imageHeight.toFloat()
            val pdfX = drawX + line.left * scaleX
            val pdfY = drawY + drawH - line.bottom * scaleY
            val boxHeight = max(6f, (line.bottom - line.top) * scaleY)
            val fontSize = (boxHeight * 0.85f).coerceIn(6f, 48f)

            try {
                canvas.beginText()
                canvas.setFontAndSize(font, fontSize)
                canvas.setTextMatrix(pdfX, pdfY)
                canvas.showText(line.text)
                canvas.endText()
            } catch (_: Exception) {
                // Skip unencodable control glyphs without aborting PDF generation
            }
        }
        canvas.restoreState()
    }
}

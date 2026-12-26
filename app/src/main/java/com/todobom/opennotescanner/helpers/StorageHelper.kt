package com.todobom.opennotescanner.helpers

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.preference.PreferenceManager
import com.todobom.opennotescanner.BuildConfig
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ScanItem(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val dateModifiedSeconds: Long,
    val sizeBytes: Long,
    val groupName: String = ""
)

data class DocumentFolder(
    val name: String,
    val itemCount: Int,
    val coverUri: Uri,
    val latestModifiedSeconds: Long
)

sealed class DeleteOutcome {
    data object Deleted : DeleteOutcome()
    data class NeedsPermission(val uri: Uri) : DeleteOutcome()
    data object Failed : DeleteOutcome()
}

sealed class RotateOutcome {
    data object Rotated : RotateOutcome()
    data class NeedsWritePermission(val uri: Uri) : RotateOutcome()
    data object Failed : RotateOutcome()
}

object StorageHelper {
    private const val TAG = "StorageHelper"
    const val DEFAULT_FOLDER = "OpenNoteScanner"
    private val ILLEGAL_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")

    @JvmStatic
    fun normalizeFolderName(raw: String?): String {
        if (raw.isNullOrBlank()) return DEFAULT_FOLDER
        var cleaned = raw.trim().replace('\\', '/')
        while (cleaned.startsWith("/")) cleaned = cleaned.removePrefix("/")
        while (cleaned.endsWith("/")) cleaned = cleaned.removeSuffix("/")

        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower.startsWith("pictures/")) {
            cleaned = cleaned.substring("pictures/".length)
        } else if (lower.startsWith("documents/")) {
            cleaned = cleaned.substring("documents/".length)
        }

        val segments = cleaned.split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { ILLEGAL_NAME_CHARS.replace(it, "_").trim() }
            .filter { it.isNotEmpty() }

        return if (segments.isEmpty()) DEFAULT_FOLDER else segments.joinToString("/")
    }

    @JvmStatic
    fun sanitizeGroupName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = ILLEGAL_NAME_CHARS.replace(raw.trim(), "_")
            .replace(".", "_")
            .trim('_', ' ')
        if (cleaned.isEmpty()) return null
        return cleaned.take(40)
    }

    @JvmStatic
    fun sanitizeTopicPrefix(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = ILLEGAL_NAME_CHARS.replace(raw.trim(), "_")
            .replace(Regex("[\\s_]+"), "_")
            .trim('_', '.')
        if (cleaned.isEmpty()) return null
        return cleaned.take(48)
    }

    @JvmStatic
    fun extractGroupName(relativePath: String?, baseFolder: String): String {
        if (relativePath.isNullOrBlank()) return ""
        val normRel = relativePath.replace('\\', '/').trim('/')
        val picturesDir = Environment.DIRECTORY_PICTURES ?: "Pictures"
        val prefix = "$picturesDir/$baseFolder".trim('/')
        if (!normRel.startsWith(prefix, ignoreCase = true)) return ""
        val tail = normRel.substring(prefix.length).trim('/')
        if (tail.isEmpty()) return ""
        return tail.substringBefore('/')
    }

    fun getConfiguredFolderName(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return normalizeFolderName(prefs.getString("storage_folder", DEFAULT_FOLDER))
    }

    fun createScanDisplayName(isPng: Boolean, scanTopic: String?, now: Date = Date()): String {
        val suffix = if (isPng) ".png" else ".jpg"
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(now)
        val safeTopic = sanitizeTopicPrefix(scanTopic)
        return if (safeTopic != null) {
            "$safeTopic-DOC-$stamp$suffix"
        } else {
            "DOC-$stamp$suffix"
        }
    }

    fun saveScannedImage(
        context: Context,
        encodedBytes: ByteArray,
        isPng: Boolean,
        scanTopic: String?,
        groupName: String? = null
    ): Uri? {
        val baseFolder = getConfiguredFolderName(context)
        val safeGroup = sanitizeGroupName(groupName)
        val subFolder = if (safeGroup != null) "$baseFolder/$safeGroup" else baseFolder
        val mimeType = if (isPng) "image/png" else "image/jpeg"
        val displayName = createScanDisplayName(isPng, scanTopic)

        val tempFile = File.createTempFile("ons_save_", if (isPng) ".png" else ".jpg", context.cacheDir)
        var pendingUri: Uri? = null
        try {
            FileOutputStream(tempFile).use { it.write(encodedBytes) }
            if (!isPng) {
                writeStandardExif(tempFile)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_PICTURES}/$subFolder"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                    put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                pendingUri = resolver.insert(collection, values)
                    ?: throw IOException("MediaStore insert returned null")

                resolver.openOutputStream(pendingUri)?.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out) }
                } ?: throw IOException("Failed to open output stream for $pendingUri")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(pendingUri, doneValues, null, null)
                return pendingUri
            } else {
                @Suppress("DEPRECATION")
                val picturesRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val targetDir = File(picturesRoot, subFolder)
                if (!targetDir.exists() && !targetDir.mkdirs()) {
                    throw IOException("Could not create directory: ${targetDir.absolutePath}")
                }
                val destFile = resolveUniqueFile(targetDir, displayName)
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(destFile).use { out -> input.copyTo(out) }
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
                return Uri.fromFile(destFile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save scanned image", e)
            pendingUri?.let { uri ->
                try {
                    context.contentResolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
            }
            return null
        } finally {
            tempFile.delete()
        }
    }

    fun overwriteImageBytes(
        context: Context,
        targetUri: Uri,
        encodedBytes: ByteArray,
        isPng: Boolean
    ): Boolean {
        val tempFile = File.createTempFile("ons_ow_", if (isPng) ".png" else ".jpg", context.cacheDir)
        return try {
            var existingComment: String? = null
            if (!isPng) {
                try {
                    context.contentResolver.openInputStream(targetUri)?.use { input ->
                        existingComment = ExifInterface(input).getAttribute(ExifInterface.TAG_USER_COMMENT)
                    }
                } catch (_: Exception) {
                }
            }
            FileOutputStream(tempFile).use { it.write(encodedBytes) }
            if (!isPng) {
                writeStandardExif(tempFile, existingComment)
            }
            if (targetUri.scheme == "file") {
                val file = File(targetUri.path ?: return false)
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(file, false).use { out -> input.copyTo(out) }
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    arrayOf(if (isPng) "image/png" else "image/jpeg"),
                    null
                )
            } else {
                val outStream = context.contentResolver.openOutputStream(targetUri, "wt")
                    ?: context.contentResolver.openOutputStream(targetUri, "w")
                    ?: return false
                outStream.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out) }
                }
                val touch = ContentValues().apply {
                    put(MediaStore.Images.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
                }
                try {
                    context.contentResolver.update(targetUri, touch, null, null)
                } catch (_: Exception) {
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "overwriteImageBytes failed for $targetUri", e)
            false
        } finally {
            tempFile.delete()
        }
    }

    fun writeBytesToOutputUri(
        context: Context,
        outputUri: Uri,
        encodedBytes: ByteArray,
        isPng: Boolean
    ): Boolean {
        val tempFile = File.createTempFile("ons_intent_", if (isPng) ".png" else ".jpg", context.cacheDir)
        return try {
            FileOutputStream(tempFile).use { it.write(encodedBytes) }
            if (!isPng) {
                writeStandardExif(tempFile)
            }
            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
                true
            } ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write image to output Uri: $outputUri", e)
            false
        } finally {
            tempFile.delete()
        }
    }

    fun writeStandardExif(jpegFile: File, existingUserComment: String? = null) {
        try {
            val exif = ExifInterface(jpegFile.absolutePath)
            val nowFormatted = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            exif.setAttribute(ExifInterface.TAG_DATETIME, nowFormatted)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, nowFormatted)
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, nowFormatted)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "OpenNoteScanner ${BuildConfig.VERSION_NAME}")
            exif.setAttribute(
                ExifInterface.TAG_USER_COMMENT,
                existingUserComment ?: "Generated using Open Note Scanner"
            )
            exif.saveAttributes()
        } catch (e: Exception) {
            Log.w(TAG, "Could not write EXIF attributes", e)
        }
    }

    fun queryScannedImages(context: Context, filterGroup: String? = null): ArrayList<ScanItem> {
        val items = ArrayList<ScanItem>()
        val baseFolder = getConfiguredFolderName(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.RELATIVE_PATH
            )
            val exactPath = "${Environment.DIRECTORY_PICTURES}/$baseFolder/"
            val selection =
                "(${MediaStore.Images.Media.RELATIVE_PATH} = ? OR ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?) " +
                    "AND ${MediaStore.Images.Media.IS_PENDING} = 0"
            val selectionArgs = arrayOf(exactPath, "$exactPath%")
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"

            try {
                context.contentResolver.query(
                    collection,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                    val modCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                    val relCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: ""
                        val mime = cursor.getString(mimeCol) ?: guessMimeFromName(name)
                        if (!isSupportedImage(name, mime)) continue
                        val rel = cursor.getString(relCol)
                        val group = extractGroupName(rel, baseFolder)
                        if (filterGroup != null && group != filterGroup) continue
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        items.add(
                            ScanItem(
                                uri = uri,
                                displayName = name,
                                mimeType = mime,
                                dateModifiedSeconds = cursor.getLong(modCol),
                                sizeBytes = cursor.getLong(sizeCol),
                                groupName = group
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying MediaStore images", e)
            }
        } else {
            val seenPaths = HashSet<String>()
            @Suppress("DEPRECATION")
            val roots = listOf(
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), baseFolder),
                File(Environment.getExternalStorageDirectory(), baseFolder)
            )
            val collected = ArrayList<Pair<File, String>>()
            for (root in roots) {
                if (!root.isDirectory) continue
                root.listFiles()?.forEach { child ->
                    if (child.isFile && isSupportedImage(child.name, guessMimeFromName(child.name))) {
                        val canonical = try { child.canonicalPath } catch (_: IOException) { child.absolutePath }
                        if (seenPaths.add(canonical)) collected.add(child to "")
                    } else if (child.isDirectory) {
                        val gName = child.name
                        child.listFiles()?.forEach { sub ->
                            if (sub.isFile && isSupportedImage(sub.name, guessMimeFromName(sub.name))) {
                                val canonical = try { sub.canonicalPath } catch (_: IOException) { sub.absolutePath }
                                if (seenPaths.add(canonical)) collected.add(sub to gName)
                            }
                        }
                    }
                }
            }
            collected.sortWith(compareByDescending<Pair<File, String>> { it.first.lastModified() }.thenByDescending { it.first.name })
            for ((file, group) in collected) {
                if (filterGroup != null && group != filterGroup) continue
                items.add(
                    ScanItem(
                        uri = Uri.fromFile(file),
                        displayName = file.name,
                        mimeType = guessMimeFromName(file.name),
                        dateModifiedSeconds = file.lastModified() / 1000L,
                        sizeBytes = file.length(),
                        groupName = group
                    )
                )
            }
        }
        return items
    }

    @JvmStatic
    fun summarizeDocumentFolders(items: List<ScanItem>): List<DocumentFolder> {
        val grouped = LinkedHashMap<String, MutableList<ScanItem>>()
        for (item in items) {
            if (item.groupName.isNotEmpty()) {
                grouped.getOrPut(item.groupName) { ArrayList() }.add(item)
            }
        }
        return grouped.entries.map { (name, list) ->
            val latest = list.maxBy { it.dateModifiedSeconds }
            DocumentFolder(
                name = name,
                itemCount = list.size,
                coverUri = latest.uri,
                latestModifiedSeconds = latest.dateModifiedSeconds
            )
        }.sortedByDescending { it.latestModifiedSeconds }
    }

    fun moveImagesToGroup(context: Context, uris: List<Uri>, targetGroupRaw: String?): Int {
        val baseFolder = getConfiguredFolderName(context)
        val safeGroup = sanitizeGroupName(targetGroupRaw)
        val subFolder = if (safeGroup != null) "$baseFolder/$safeGroup" else baseFolder
        var moved = 0

        for (uri in uris) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$subFolder")
                    }
                    val updated = context.contentResolver.update(uri, values, null, null)
                    if (updated > 0) moved++
                } else if (uri.scheme == "file") {
                    val srcFile = File(uri.path ?: continue)
                    @Suppress("DEPRECATION")
                    val destDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), subFolder)
                    if (!destDir.exists()) destDir.mkdirs()
                    val destFile = resolveUniqueFile(destDir, srcFile.name)
                    if (srcFile.renameTo(destFile)) {
                        MediaScannerConnection.scanFile(
                            context,
                            arrayOf(srcFile.absolutePath, destFile.absolutePath),
                            null,
                            null
                        )
                        moved++
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed moving $uri to group $safeGroup", e)
            }
        }
        return moved
    }

    fun deleteImage(context: Context, uri: Uri): DeleteOutcome {
        return try {
            if (uri.scheme == "file") {
                val path = uri.path ?: return DeleteOutcome.Failed
                val file = File(path)
                val deleted = !file.exists() || file.delete()
                if (deleted) {
                    @Suppress("DEPRECATION")
                    try {
                        context.contentResolver.delete(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            "${MediaStore.Images.Media.DATA} = ?",
                            arrayOf(file.absolutePath)
                        )
                    } catch (_: Exception) {
                    }
                    DeleteOutcome.Deleted
                } else {
                    DeleteOutcome.Failed
                }
            } else {
                val rows = context.contentResolver.delete(uri, null, null)
                if (rows > 0) DeleteOutcome.Deleted else DeleteOutcome.Failed
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (e is RecoverableSecurityException || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            ) {
                DeleteOutcome.NeedsPermission(uri)
            } else {
                Log.e(TAG, "SecurityException deleting $uri", e)
                DeleteOutcome.Failed
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed deleting $uri", e)
            DeleteOutcome.Failed
        }
    }

    fun rotateImageClockwise90(context: Context, uri: Uri): RotateOutcome {
        val isPng = isPngUri(context, uri)
        val tempFile = File.createTempFile("ons_rot_", if (isPng) ".png" else ".jpg", context.cacheDir)
        return try {
            var existingComment: String? = null
            var exifOrientation = ExifInterface.ORIENTATION_NORMAL

            if (!isPng) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    existingComment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
                    exifOrientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }

            val sourceBitmap = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: return RotateOutcome.Failed

            val matrix = Matrix()
            val baseRotation = when (exifOrientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            matrix.postRotate(baseRotation + 90f)

            val rotated = Bitmap.createBitmap(
                sourceBitmap,
                0,
                0,
                sourceBitmap.width,
                sourceBitmap.height,
                matrix,
                true
            )
            if (rotated !== sourceBitmap) {
                sourceBitmap.recycle()
            }

            try {
                FileOutputStream(tempFile).use { out ->
                    val fmt = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    val quality = if (isPng) 100 else 94
                    if (!rotated.compress(fmt, quality, out)) {
                        return RotateOutcome.Failed
                    }
                }
            } finally {
                rotated.recycle()
            }

            if (!isPng) {
                writeStandardExif(tempFile, existingComment)
            }

            if (uri.scheme == "file") {
                val targetFile = File(uri.path ?: return RotateOutcome.Failed)
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(targetFile, false).use { out -> input.copyTo(out) }
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(targetFile.absolutePath),
                    arrayOf(if (isPng) "image/png" else "image/jpeg"),
                    null
                )
            } else {
                val outStream = context.contentResolver.openOutputStream(uri, "wt")
                    ?: context.contentResolver.openOutputStream(uri, "w")
                    ?: return RotateOutcome.Failed
                outStream.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out) }
                }
                val touchValues = ContentValues().apply {
                    put(MediaStore.Images.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
                }
                try {
                    context.contentResolver.update(uri, touchValues, null, null)
                } catch (_: Exception) {
                }
            }
            RotateOutcome.Rotated
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                RotateOutcome.NeedsWritePermission(uri)
            } else {
                Log.e(TAG, "SecurityException rotating $uri", e)
                RotateOutcome.Failed
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed rotating $uri", e)
            RotateOutcome.Failed
        } finally {
            tempFile.delete()
        }
    }

    fun toShareableUri(context: Context, uri: Uri): Uri {
        return if (uri.scheme == "file") {
            val file = File(uri.path ?: return uri)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            uri
        }
    }

    fun getMimeType(context: Context, uri: Uri): String {
        val resolverType = try {
            context.contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        if (!resolverType.isNullOrBlank()) return resolverType
        return guessMimeFromName(uri.toString())
    }

    fun isPngUri(context: Context, uri: Uri): Boolean {
        return getMimeType(context, uri).equals("image/png", ignoreCase = true)
    }

    fun copyUriToUri(context: Context, sourceUri: Uri, targetUri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    input.copyTo(out)
                    true
                } ?: false
            } ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Failed copying $sourceUri -> $targetUri", e)
            false
        }
    }

    private fun isSupportedImage(name: String, mime: String): Boolean {
        if (mime.equals("image/jpeg", ignoreCase = true) || mime.equals("image/png", ignoreCase = true)) {
            return true
        }
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return false
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return AppConstant.FILE_EXTN.contains(ext)
    }

    private fun guessMimeFromName(name: String): String {
        val ext = MimeTypeMap.getFileExtensionFromUrl(name).ifEmpty {
            val dot = name.lastIndexOf('.')
            if (dot >= 0) name.substring(dot + 1) else ""
        }.lowercase(Locale.ROOT)
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "pdf" -> "application/pdf"
            else -> "image/jpeg"
        }
    }

    private fun resolveUniqueFile(dir: File, displayName: String): File {
        var candidate = File(dir, displayName)
        if (!candidate.exists()) return candidate
        val dot = displayName.lastIndexOf('.')
        val stem = if (dot > 0) displayName.substring(0, dot) else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$index$ext")
            index++
        }
        return candidate
    }
}

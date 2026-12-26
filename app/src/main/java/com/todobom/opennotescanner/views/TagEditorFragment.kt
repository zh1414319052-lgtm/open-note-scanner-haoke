package com.todobom.opennotescanner.views

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.DialogFragment
import com.todobom.opennotescanner.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * EXIF UserComment tag editor supporting both content:// and file:// URIs.
 * Created by allgood on 29/05/16.
 */
class TagEditorFragment : DialogFragment() {
    private var mRunOnDetach: Runnable? = null
    private var fileUri: Uri? = null
    private val stdTagsState = BooleanArray(7)
    private val stdTags = arrayOf("rocket", "gift", "tv", "bell", "game", "star", "magnet")
    private val stdTagsButtons = arrayOfNulls<ImageView>(7)
    private val ioExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uriString = arguments?.getString(ARG_FILE_URI)
        fileUri = uriString?.let { Uri.parse(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val tagEditorView = inflater.inflate(R.layout.tageditor_view, container, false)
        dialog?.window?.requestFeature(Window.FEATURE_NO_TITLE)
        stdTagsButtons[0] = tagEditorView.findViewById(R.id.buttonRocket)
        stdTagsButtons[1] = tagEditorView.findViewById(R.id.buttonGift)
        stdTagsButtons[2] = tagEditorView.findViewById(R.id.buttonTv)
        stdTagsButtons[3] = tagEditorView.findViewById(R.id.buttonBell)
        stdTagsButtons[4] = tagEditorView.findViewById(R.id.buttonGame)
        stdTagsButtons[5] = tagEditorView.findViewById(R.id.buttonStar)
        stdTagsButtons[6] = tagEditorView.findViewById(R.id.buttonMagnet)

        for (i in stdTags.indices) {
            stdTagsButtons[i]?.setOnClickListener {
                stdTagsState[i] = !stdTagsState[i]
                updateTagTint(i)
            }
        }
        refreshAllTagTints()

        val tagDoneButton = tagEditorView.findViewById<Button>(R.id.tag_done)
        tagDoneButton.setOnClickListener {
            tagDoneButton.isEnabled = false
            saveTagsAsync { success ->
                if (!isAdded) return@saveTagsAsync
                val ctx = context ?: return@saveTagsAsync
                Toast.makeText(
                    ctx,
                    if (success) R.string.tags_saved else R.string.tags_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
                dismissAllowingStateLoss()
            }
        }
        return tagEditorView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        loadTagsAsync()
    }

    private fun updateTagTint(index: Int) {
        val ctx = context ?: return
        val colorRes = if (stdTagsState[index]) R.color.tag_active else R.color.tag_inactive
        stdTagsButtons[index]?.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, colorRes))
    }

    private fun refreshAllTagTints() {
        for (i in stdTags.indices) {
            updateTagTint(i)
        }
    }

    private fun loadTagsAsync() {
        val uri = fileUri ?: return
        val appContext = context?.applicationContext ?: return
        ioExecutor.execute {
            val loaded = BooleanArray(stdTags.size)
            try {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    val userComment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT) ?: ""
                    for (i in stdTags.indices) {
                        loaded[i] = userComment.contains("<${stdTags[i]}>")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed loading tags from $uri", e)
            }
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                for (i in stdTags.indices) {
                    stdTagsState[i] = loaded[i]
                }
                refreshAllTagTints()
            }
        }
    }

    private fun saveTagsAsync(onComplete: (Boolean) -> Unit) {
        val uri = fileUri
        val appContext = context?.applicationContext
        if (uri == null || appContext == null) {
            onComplete(false)
            return
        }
        val stateSnapshot = stdTagsState.copyOf()
        ioExecutor.execute {
            var success = false
            val tempFile = File.createTempFile("ons_exif_", ".jpg", appContext.cacheDir)
            try {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("Cannot open input stream")

                val exif = ExifInterface(tempFile.absolutePath)
                val existing = exif.getAttribute(ExifInterface.TAG_USER_COMMENT) ?: ""
                val updated = applyTagStates(existing, stdTags, stateSnapshot)
                exif.setAttribute(ExifInterface.TAG_USER_COMMENT, updated)
                exif.saveAttributes()

                if (uri.scheme == "file") {
                    val destFile = File(uri.path ?: throw IllegalStateException("Missing file path"))
                    FileInputStream(tempFile).use { input ->
                        FileOutputStream(destFile, false).use { out -> input.copyTo(out) }
                    }
                } else {
                    val outStream = appContext.contentResolver.openOutputStream(uri, "wt")
                        ?: appContext.contentResolver.openOutputStream(uri, "w")
                        ?: throw IllegalStateException("Cannot open output stream")
                    outStream.use { out ->
                        FileInputStream(tempFile).use { input -> input.copyTo(out) }
                    }
                }
                success = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed saving tags to $uri", e)
            } finally {
                tempFile.delete()
            }
            activity?.runOnUiThread { onComplete(success) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
    }

    override fun onDetach() {
        super.onDetach()
        mRunOnDetach?.run()
    }

    fun setRunOnDetach(runOnDetach: Runnable?) {
        mRunOnDetach = runOnDetach
    }

    companion object {
        private const val TAG = "TagEditorFragment"
        private const val ARG_FILE_URI = "arg_file_uri"

        @JvmStatic
        fun newInstance(uri: Uri): TagEditorFragment {
            return TagEditorFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_FILE_URI, uri.toString())
                }
            }
        }

        @JvmStatic
        fun applyTagStates(
            initialComment: String?,
            tags: Array<String>,
            states: BooleanArray
        ): String {
            var comment = initialComment ?: ""
            for (i in tags.indices) {
                val token = "<${tags[i]}>"
                if (i < states.size && states[i]) {
                    if (!comment.contains(token)) {
                        comment += token
                    }
                } else if (comment.contains(token)) {
                    comment = comment.replace(token, "")
                }
            }
            return comment
        }
    }
}

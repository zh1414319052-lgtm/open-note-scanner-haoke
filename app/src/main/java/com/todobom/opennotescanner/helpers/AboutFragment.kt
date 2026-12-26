package com.todobom.opennotescanner.helpers

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.todobom.opennotescanner.BuildConfig
import com.todobom.opennotescanner.R
import com.todobom.opennotescanner.updates.HaokeUpdateController
import io.noties.markwon.Markwon

class AboutFragment : DialogFragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val aboutView = inflater.inflate(R.layout.about_view, container, false)
        dialog?.window?.requestFeature(Window.FEATURE_NO_TITLE)
        return aboutView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val hostActivity = activity ?: return
        val window = dialog?.window ?: return

        val metrics = resources.displayMetrics
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setLayout((metrics.widthPixels * 0.92).toInt(), (metrics.heightPixels * 0.84).toInt())
        window.setGravity(Gravity.CENTER)

        val versionText = view.findViewById<TextView>(R.id.about_version)
        versionText.text = "${getString(R.string.app_name)}  v${BuildConfig.VERSION_NAME}"

        val markdownView = view.findViewById<TextView>(R.id.about_markdown)
        val markwon = Markwon.create(hostActivity)
        try {
            val content = hostActivity.assets.open(getString(R.string.about_filename))
                .bufferedReader()
                .use { it.readText() }
            markwon.setMarkdown(markdownView, content)
            markdownView.movementMethod = LinkMovementMethod.getInstance()
        } catch (_: Exception) {
            markdownView.text = getString(R.string.about_load_error)
        }

        val checkUpdateButton = view.findViewById<Button>(R.id.about_check_update)
        checkUpdateButton.setOnClickListener {
            HaokeUpdateController.checkManually(hostActivity)
        }

        val haokeButton = view.findViewById<Button>(R.id.about_haoke_tools)
        haokeButton.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(HAOKE_URL)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(hostActivity, R.string.no_browser_found, Toast.LENGTH_SHORT).show()
            }
        }

        val shareButton = view.findViewById<Button>(R.id.about_shareapp)
        shareButton.setOnClickListener {
            val shareBody = getString(R.string.share_app_body) + UPSTREAM_URL
            val sharingIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_app_subject))
                putExtra(Intent.EXTRA_TEXT, shareBody)
            }
            startActivity(Intent.createChooser(sharingIntent, getString(R.string.share_app_using)))
        }
    }

    companion object {
        const val HAOKE_URL = "https://haoke.org"
        private const val UPSTREAM_URL = "https://github.com/allgood/OpenNoteScanner"
    }
}

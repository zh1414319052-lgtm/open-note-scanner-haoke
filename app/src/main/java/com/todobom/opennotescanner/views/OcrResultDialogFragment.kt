package com.todobom.opennotescanner.views

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.DialogFragment
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.R
import com.todobom.opennotescanner.helpers.OcrEngine
import com.todobom.opennotescanner.helpers.OcrLanguage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class OcrResultDialogFragment : DialogFragment() {

    private lateinit var langChips: ChipGroup
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultEdit: EditText
    private lateinit var copyBtn: Button
    private lateinit var shareBtn: Button
    private lateinit var exportTxtBtn: Button

    private val executor = Executors.newSingleThreadExecutor()
    private val runId = AtomicInteger(0)
    private var imageUri: Uri? = null
    private var currentLang: OcrLanguage = OcrLanguage.MIXED_ZH_EN

    private val saveTxtLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { targetUri ->
        if (targetUri == null) return@registerForActivityResult
        val text = resultEdit.text?.toString().orEmpty()
        val appCtx = context?.applicationContext ?: return@registerForActivityResult
        executor.execute {
            val ok = try {
                appCtx.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    true
                } ?: false
            } catch (_: Exception) {
                false
            }
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                Toast.makeText(
                    requireContext(),
                    if (ok) R.string.ocr_export_txt_success else R.string.ocr_export_txt_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        imageUri = arguments?.getString(ARG_URI)?.let { Uri.parse(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        dialog?.window?.requestFeature(Window.FEATURE_NO_TITLE)
        return inflater.inflate(R.layout.dialog_ocr_result, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dialog?.window?.let { win ->
            val metrics = resources.displayMetrics
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setLayout((metrics.widthPixels * 0.94).toInt(), (metrics.heightPixels * 0.80).toInt())
            win.setGravity(Gravity.CENTER)
        }

        langChips = view.findViewById(R.id.ocrLangChips)
        progressBar = view.findViewById(R.id.ocrProgressBar)
        statusText = view.findViewById(R.id.ocrStatusText)
        resultEdit = view.findViewById(R.id.ocrResultEdit)
        copyBtn = view.findViewById(R.id.ocrCopyBtn)
        shareBtn = view.findViewById(R.id.ocrShareBtn)
        exportTxtBtn = view.findViewById(R.id.ocrExportTxtBtn)

        view.findViewById<Button>(R.id.ocrCloseBtn).setOnClickListener { dismissAllowingStateLoss() }

        langChips.setOnCheckedStateChangeListener { _, checkedIds ->
            val selected = when (checkedIds.firstOrNull()) {
                R.id.ocrChipZh -> OcrLanguage.ZH_ONLY
                R.id.ocrChipEn -> OcrLanguage.EN_ONLY
                else -> OcrLanguage.MIXED_ZH_EN
            }
            if (selected != currentLang) {
                currentLang = selected
                runOcrAsync()
            }
        }

        copyBtn.setOnClickListener {
            val txt = resultEdit.text?.toString().orEmpty()
            if (txt.isEmpty()) return@setOnClickListener
            val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("OCR", txt))
            Toast.makeText(requireContext(), R.string.ocr_copied, Toast.LENGTH_SHORT).show()
        }

        shareBtn.setOnClickListener {
            val txt = resultEdit.text?.toString().orEmpty()
            if (txt.isEmpty()) return@setOnClickListener
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, txt)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
        }

        exportTxtBtn.setOnClickListener {
            val txt = resultEdit.text?.toString().orEmpty()
            if (txt.isEmpty()) return@setOnClickListener
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            saveTxtLauncher.launch("OCR-$stamp.txt")
        }

        runOcrAsync()
    }

    private fun runOcrAsync() {
        val uri = imageUri ?: return
        val appCtx = context?.applicationContext ?: return
        val lang = currentLang
        val token = runId.incrementAndGet()

        progressBar.visibility = View.VISIBLE
        statusText.setText(R.string.ocr_recognizing)
        setActionsEnabled(false)

        executor.execute {
            val res = OcrEngine.recognizeUri(appCtx, uri, lang)
            activity?.runOnUiThread {
                if (!isAdded || token != runId.get()) return@runOnUiThread
                progressBar.visibility = View.GONE
                if (res.fullText.isBlank()) {
                    statusText.setText(R.string.ocr_empty_result)
                    resultEdit.setText("")
                    setActionsEnabled(false)
                } else {
                    statusText.text = getString(R.string.ocr_done_chars, res.fullText.length)
                    resultEdit.setText(res.fullText)
                    setActionsEnabled(true)
                }
            }
        }
    }

    private fun setActionsEnabled(enabled: Boolean) {
        copyBtn.isEnabled = enabled
        shareBtn.isEnabled = enabled
        exportTxtBtn.isEnabled = enabled
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    companion object {
        private const val ARG_URI = "arg_uri"

        @JvmStatic
        fun newInstance(uri: Uri): OcrResultDialogFragment {
            return OcrResultDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_URI, uri.toString())
                }
            }
        }
    }
}

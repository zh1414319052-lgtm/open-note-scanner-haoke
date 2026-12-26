package com.todobom.opennotescanner.views

import android.content.ActivityNotFoundException
import android.content.ClipData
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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.R
import com.todobom.opennotescanner.helpers.PdfExportOptions
import com.todobom.opennotescanner.helpers.PdfExportResult
import com.todobom.opennotescanner.helpers.PdfHelper
import com.todobom.opennotescanner.helpers.PdfPageSizeMode
import com.todobom.opennotescanner.helpers.PdfQualityPreset
import com.todobom.opennotescanner.helpers.StorageHelper
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Advanced PDF Export Dialog supporting:
 * - Drag-and-drop page reordering + per-page removal
 * - Custom PDF filename
 * - Page size selection (A4 / Original / US Letter)
 * - Quality / compression presets (High / Standard / Compact)
 * - Optional offline dual-layer searchable OCR text embedding
 */
class PdfExportDialogFragment : DialogFragment() {

    private lateinit var fileNameEdit: EditText
    private lateinit var pageSizeChips: ChipGroup
    private lateinit var qualityChips: ChipGroup
    private lateinit var ocrLayerSwitch: SwitchCompat
    private lateinit var pageListView: RecyclerView
    private lateinit var pageCountHeader: TextView
    private lateinit var progressContainer: View
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var exportBtn: Button

    private val orderedUris = ArrayList<Uri>()
    private lateinit var pageAdapter: PdfPageOrderAdapter
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var pendingSaveAsUri: Uri? = null

    private val savePdfAsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { targetUri ->
        val sourceUri = pendingSaveAsUri
        pendingSaveAsUri = null
        val appCtx = context?.applicationContext ?: return@registerForActivityResult
        if (targetUri == null || sourceUri == null) return@registerForActivityResult
        ioExecutor.execute {
            val ok = StorageHelper.copyUriToUri(appCtx, sourceUri, targetUri)
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                Toast.makeText(
                    requireContext(),
                    if (ok) R.string.pdf_save_as_success else R.string.pdf_save_as_failed,
                    Toast.LENGTH_SHORT
                ).show()
                dismissAllowingStateLoss()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = arguments?.getStringArrayList(ARG_URIS) ?: arrayListOf()
        orderedUris.clear()
        raw.forEach { orderedUris.add(Uri.parse(it)) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        dialog?.window?.requestFeature(Window.FEATURE_NO_TITLE)
        return inflater.inflate(R.layout.dialog_pdf_export, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dialog?.window?.let { win ->
            val metrics = resources.displayMetrics
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setLayout((metrics.widthPixels * 0.94).toInt(), (metrics.heightPixels * 0.86).toInt())
            win.setGravity(Gravity.CENTER)
        }

        fileNameEdit = view.findViewById(R.id.pdfFileNameInput)
        pageSizeChips = view.findViewById(R.id.pdfPageSizeChips)
        qualityChips = view.findViewById(R.id.pdfQualityChips)
        ocrLayerSwitch = view.findViewById(R.id.pdfOcrLayerSwitch)
        pageListView = view.findViewById(R.id.pdfPageOrderList)
        pageCountHeader = view.findViewById(R.id.pdfPageOrderHeader)
        progressContainer = view.findViewById(R.id.pdfExportProgressBox)
        progressText = view.findViewById(R.id.pdfExportProgressText)
        progressBar = view.findViewById(R.id.pdfExportProgressBar)
        exportBtn = view.findViewById(R.id.pdfConfirmExportBtn)

        val defaultPrefix = arguments?.getString(ARG_DEFAULT_NAME)?.takeIf { it.isNotBlank() } ?: "PDF"
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        fileNameEdit.setText("$defaultPrefix-$stamp")

        view.findViewById<Button>(R.id.pdfCancelBtn).setOnClickListener { dismissAllowingStateLoss() }

        pageAdapter = PdfPageOrderAdapter(
            uris = orderedUris,
            onRemove = { pos ->
                if (pos in orderedUris.indices) {
                    orderedUris.removeAt(pos)
                    pageAdapter.notifyDataSetChanged()
                    updatePageHeader()
                }
            },
            onMoveUp = { pos ->
                if (pos > 0 && pos < orderedUris.size) {
                    Collections.swap(orderedUris, pos, pos - 1)
                    pageAdapter.notifyDataSetChanged()
                }
            },
            onMoveDown = { pos ->
                if (pos >= 0 && pos < orderedUris.lastIndex) {
                    Collections.swap(orderedUris, pos, pos + 1)
                    pageAdapter.notifyDataSetChanged()
                }
            }
        )

        pageListView.layoutManager = LinearLayoutManager(requireContext())
        pageListView.adapter = pageAdapter

        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                Collections.swap(orderedUris, from, to)
                pageAdapter.notifyItemMoved(from, to)
                pageAdapter.notifyItemChanged(from)
                pageAdapter.notifyItemChanged(to)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
        })
        touchHelper.attachToRecyclerView(pageListView)

        updatePageHeader()

        exportBtn.setOnClickListener { startExportAsync() }
    }

    private fun updatePageHeader() {
        pageCountHeader.text = getString(R.string.pdf_page_order_header, orderedUris.size)
        exportBtn.isEnabled = orderedUris.isNotEmpty()
    }

    private fun startExportAsync() {
        if (orderedUris.isEmpty()) return
        val appCtx = context?.applicationContext ?: return

        val sizeMode = when (pageSizeChips.checkedChipId) {
            R.id.pdfSizeOriginal -> PdfPageSizeMode.ORIGINAL
            R.id.pdfSizeLetter -> PdfPageSizeMode.LETTER
            else -> PdfPageSizeMode.A4
        }
        val quality = when (qualityChips.checkedChipId) {
            R.id.pdfQualityHigh -> PdfQualityPreset.HIGH
            R.id.pdfQualityCompact -> PdfQualityPreset.COMPACT
            else -> PdfQualityPreset.STANDARD
        }
        val options = PdfExportOptions(
            customFileName = fileNameEdit.text?.toString(),
            pageSizeMode = sizeMode,
            quality = quality,
            embedSearchableOcr = ocrLayerSwitch.isChecked
        )
        val urisSnapshot = ArrayList(orderedUris)

        exportBtn.isEnabled = false
        progressContainer.visibility = View.VISIBLE
        progressBar.max = urisSnapshot.size
        progressBar.progress = 0
        progressText.text = getString(R.string.pdf_exporting_page, 1, urisSnapshot.size)
        isCancelable = false

        ioExecutor.execute {
            val result = PdfHelper.mergeImagesToPdf(appCtx, urisSnapshot, options) { cur, tot ->
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    progressBar.progress = cur
                    progressText.text = getString(R.string.pdf_exporting_page, cur, tot)
                }
            }
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                isCancelable = true
                progressContainer.visibility = View.GONE
                exportBtn.isEnabled = true
                if (result == null) {
                    Toast.makeText(requireContext(), R.string.pdf_export_failed, Toast.LENGTH_LONG).show()
                } else {
                    showExportResultDialog(result)
                }
            }
        }
    }

    private fun showExportResultDialog(result: PdfExportResult) {
        val ctx = requireContext()
        val msg = if (result.searchableOcrEmbedded) {
            getString(R.string.pdf_export_success_ocr_message, result.displayPath, result.pageCount)
        } else {
            getString(R.string.pdf_export_success_message, result.displayPath)
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.pdf_export_success_title)
            .setMessage(msg)
            .setPositiveButton(R.string.pdf_action_open) { _, _ ->
                val shareUri = StorageHelper.toShareableUri(ctx, result.uri)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(shareUri, "application/pdf")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(ctx, R.string.pdf_no_viewer, Toast.LENGTH_LONG).show()
                }
                dismissAllowingStateLoss()
            }
            .setNeutralButton(R.string.pdf_action_share) { _, _ ->
                val shareUri = StorageHelper.toShareableUri(ctx, result.uri)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    clipData = ClipData.newRawUri("pdf", shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, getString(R.string.share_pdf_chooser)))
                dismissAllowingStateLoss()
            }
            .setNegativeButton(R.string.pdf_action_save_as) { _, _ ->
                pendingSaveAsUri = result.uri
                savePdfAsLauncher.launch(result.displayName)
            }
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
    }

    private class PdfPageOrderAdapter(
        private val uris: List<Uri>,
        private val onRemove: (Int) -> Unit,
        private val onMoveUp: (Int) -> Unit,
        private val onMoveDown: (Int) -> Unit
    ) : RecyclerView.Adapter<PdfPageOrderAdapter.PageVH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_pdf_page, parent, false)
            return PageVH(v)
        }

        override fun onBindViewHolder(holder: PageVH, position: Int) {
            holder.bind(uris[position], position, uris.size)
        }

        override fun getItemCount(): Int = uris.size

        inner class PageVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val thumb: ImageView = itemView.findViewById(R.id.pdfPageThumb)
            private val label: TextView = itemView.findViewById(R.id.pdfPageLabel)
            private val upBtn: Button = itemView.findViewById(R.id.pdfPageUpBtn)
            private val downBtn: Button = itemView.findViewById(R.id.pdfPageDownBtn)
            private val removeBtn: ImageButton = itemView.findViewById(R.id.pdfPageRemoveBtn)

            fun bind(uri: Uri, pos: Int, total: Int) {
                thumb.load(uri) { size(120, 120) }
                label.text = itemView.context.getString(R.string.pdf_page_item_label, pos + 1)
                upBtn.isEnabled = pos > 0
                downBtn.isEnabled = pos < total - 1
                upBtn.setOnClickListener { onMoveUp(bindingAdapterPosition) }
                downBtn.setOnClickListener { onMoveDown(bindingAdapterPosition) }
                removeBtn.setOnClickListener { onRemove(bindingAdapterPosition) }
            }
        }
    }

    companion object {
        private const val ARG_URIS = "arg_uris"
        private const val ARG_DEFAULT_NAME = "arg_default_name"

        @JvmStatic
        fun newInstance(uris: ArrayList<Uri>, defaultName: String?): PdfExportDialogFragment {
            return PdfExportDialogFragment().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_URIS, ArrayList(uris.map { it.toString() }))
                    putString(ARG_DEFAULT_NAME, defaultName)
                }
            }
        }
    }
}

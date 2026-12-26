package com.todobom.opennotescanner

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.helpers.AboutFragment
import com.todobom.opennotescanner.helpers.DeleteOutcome
import com.todobom.opennotescanner.helpers.DocumentFolder
import com.todobom.opennotescanner.helpers.ScanItem
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.views.PdfExportDialogFragment
import java.util.concurrent.Executors

class GalleryGridActivity : BaseLocaleActivity() {

    private var mImport: MenuItem? = null
    private var mIdCard: MenuItem? = null
    private var mMoveGroup: MenuItem? = null
    private var mShare: MenuItem? = null
    private var mDelete: MenuItem? = null
    private var mPdfExport: MenuItem? = null
    private var mSelectAll: MenuItem? = null
    private var mClearSelection: MenuItem? = null

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: View
    private lateinit var folderStripContainer: View
    private lateinit var folderChipGroup: ChipGroup
    private lateinit var adapter: ScanThumbAdapter

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val allItems = ArrayList<ScanItem>()
    private val selectedUris = LinkedHashSet<Uri>()
    private var activeGroupFilter: String? = null // null = All, "" = Ungrouped, else folder name
    private var selectionMode = false

    private val deletePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            clearSelection()
            loadScansAsync()
        }
    }

    private val importImagesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val intent = Intent(this, ScanReviewActivity::class.java).apply {
            putExtra(ScanReviewActivity.EXTRA_MODE, ScanReviewActivity.MODE_IMPORT_MULTI)
            putParcelableArrayListExtra(ScanReviewActivity.EXTRA_INPUT_URIS, ArrayList(uris))
            if (!activeGroupFilter.isNullOrEmpty()) {
                putExtra(ScanReviewActivity.EXTRA_TARGET_GROUP, activeGroupFilter)
            }
        }
        startActivity(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = false, navBarColorRes = R.color.swiss_bg)
        setContentView(R.layout.activity_gallery)
        setupSwissToolbar(getString(R.string.title_activity_gallery))

        val root = findViewById<View>(R.id.galleryRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        folderStripContainer = findViewById(R.id.folderStripContainer)
        folderChipGroup = findViewById(R.id.folderChipGroup)
        emptyView = findViewById(R.id.galleryEmptyView)
        findViewById<Button>(R.id.galleryEmptyAction).setOnClickListener { finish() }
        findViewById<Button>(R.id.galleryEmptyImportAction).setOnClickListener {
            importImagesLauncher.launch(arrayOf("image/*"))
        }

        adapter = ScanThumbAdapter(
            isSelected = { uri -> selectedUris.contains(uri) },
            onItemClick = { position, item ->
                if (selectionMode) {
                    toggleSelection(item.uri)
                } else {
                    val intent = Intent(this, FullScreenViewActivity::class.java).apply {
                        putExtra("position", position)
                        if (activeGroupFilter != null) {
                            putExtra(FullScreenViewActivity.EXTRA_FILTER_GROUP, activeGroupFilter)
                        }
                    }
                    startActivity(intent)
                }
            },
            onItemLongClick = { _, item ->
                if (!selectionMode) {
                    selectionMode = true
                }
                toggleSelection(item.uri)
            }
        )

        recyclerView = findViewById(R.id.recyclerview)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = GridLayoutManager(this, 3)
        recyclerView.adapter = adapter

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selectionMode) {
                    clearSelection()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        loadScansAsync()
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
    }

    private fun loadScansAsync() {
        ioExecutor.execute {
            val items = StorageHelper.queryScannedImages(applicationContext, null)
            val folders = StorageHelper.summarizeDocumentFolders(items)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allItems.clear()
                allItems.addAll(items)
                if (activeGroupFilter != null && activeGroupFilter!!.isNotEmpty() &&
                    folders.none { it.name == activeGroupFilter }
                ) {
                    activeGroupFilter = null
                }
                rebuildFolderChips(folders)
                applyActiveFilter()
            }
        }
    }

    private fun rebuildFolderChips(folders: List<DocumentFolder>) {
        folderChipGroup.removeAllViews()
        if (allItems.isEmpty()) {
            folderStripContainer.visibility = View.GONE
            return
        }
        folderStripContainer.visibility = View.VISIBLE

        val allChip = createFilterChip(
            label = getString(R.string.folder_all_count, allItems.size),
            checked = activeGroupFilter == null
        ) {
            activeGroupFilter = null
            applyActiveFilter()
        }
        folderChipGroup.addView(allChip)

        val ungroupedCount = allItems.count { it.groupName.isEmpty() }
        if (folders.isNotEmpty() && ungroupedCount > 0) {
            val ungroupedChip = createFilterChip(
                label = getString(R.string.folder_ungrouped_count, ungroupedCount),
                checked = activeGroupFilter == ""
            ) {
                activeGroupFilter = ""
                applyActiveFilter()
            }
            folderChipGroup.addView(ungroupedChip)
        }

        for (folder in folders) {
            val chip = createFilterChip(
                label = "${folder.name} (${folder.itemCount})",
                checked = activeGroupFilter == folder.name
            ) {
                activeGroupFilter = folder.name
                applyActiveFilter()
            }
            chip.setOnLongClickListener {
                showFolderActionsDialog(folder)
                true
            }
            folderChipGroup.addView(chip)
        }
    }

    private fun createFilterChip(label: String, checked: Boolean, onClick: () -> Unit): Chip {
        return Chip(this).apply {
            text = label
            isCheckable = true
            isChecked = checked
            chipBackgroundColor = ContextCompat.getColorStateList(this@GalleryGridActivity, R.color.chip_bg_tint)
            setTextColor(ContextCompat.getColorStateList(this@GalleryGridActivity, R.color.chip_text_tint))
            chipStrokeColor = ContextCompat.getColorStateList(this@GalleryGridActivity, R.color.chip_stroke_tint)
            chipStrokeWidth = resources.displayMetrics.density
            chipCornerRadius = 99f * resources.displayMetrics.density
            chipMinHeight = 34f * resources.displayMetrics.density
            textSize = 12.5f
            setEnsureMinTouchTargetSize(false)
            setOnClickListener { onClick() }
        }
    }

    private fun applyActiveFilter() {
        val visible = when (val f = activeGroupFilter) {
            null -> ArrayList(allItems)
            else -> ArrayList(allItems.filter { it.groupName == f })
        }
        val validUris = visible.map { it.uri }.toHashSet()
        selectedUris.retainAll(validUris)
        if (selectedUris.isEmpty()) {
            selectionMode = false
        }
        adapter.submitList(visible)
        emptyView.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        recyclerView.visibility = if (visible.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.galleryFooterHint)?.visibility =
            if (visible.isEmpty()) View.GONE else View.VISIBLE
        updateSelectionUi()
    }

    private fun showFolderActionsDialog(folder: DocumentFolder) {
        val actions = arrayOf(
            getString(R.string.folder_export_pdf),
            getString(R.string.folder_rename)
        )
        AlertDialog.Builder(this)
            .setTitle("${folder.name} (${folder.itemCount})")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        val uris = ArrayList(allItems.filter { it.groupName == folder.name }.reversed().map { it.uri })
                        if (uris.isNotEmpty()) {
                            PdfExportDialogFragment.newInstance(uris, folder.name)
                                .show(supportFragmentManager, "pdf_export_dialog")
                        }
                    }
                    1 -> promptRenameFolder(folder.name)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptRenameFolder(oldName: String) {
        val input = EditText(this).apply {
            setText(oldName)
            setSelection(oldName.length)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_rename)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val newName = StorageHelper.sanitizeGroupName(input.text?.toString())
                if (newName == null || newName == oldName) {
                    Toast.makeText(this, R.string.folder_name_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val targets = allItems.filter { it.groupName == oldName }.map { it.uri }
                ioExecutor.execute {
                    val moved = StorageHelper.moveImagesToGroup(applicationContext, targets, newName)
                    runOnUiThread {
                        if (activeGroupFilter == oldName) activeGroupFilter = newName
                        Toast.makeText(
                            this,
                            getString(R.string.folder_moved_count, moved, newName),
                            Toast.LENGTH_SHORT
                        ).show()
                        loadScansAsync()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptMoveSelectedToGroup() {
        val targets = selectedUris.toList()
        if (targets.isEmpty()) return
        val existingFolders = StorageHelper.summarizeDocumentFolders(allItems).map { it.name }
        val options = ArrayList<String>()
        options.add(getString(R.string.folder_new_option))
        options.add(getString(R.string.folder_ungrouped_option))
        options.addAll(existingFolders)

        AlertDialog.Builder(this)
            .setTitle(R.string.folder_move_selected_title)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> promptNewGroupNameForMove(targets)
                    1 -> executeMoveToGroup(targets, null)
                    else -> executeMoveToGroup(targets, existingFolders[which - 2])
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptNewGroupNameForMove(targets: List<Uri>) {
        val input = EditText(this).apply {
            hint = getString(R.string.folder_name_hint)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_create_or_move_title)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val group = StorageHelper.sanitizeGroupName(input.text?.toString())
                if (group == null) {
                    Toast.makeText(this, R.string.folder_name_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    executeMoveToGroup(targets, group)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun executeMoveToGroup(targets: List<Uri>, groupName: String?) {
        ioExecutor.execute {
            val moved = StorageHelper.moveImagesToGroup(applicationContext, targets, groupName)
            runOnUiThread {
                val label = groupName ?: getString(R.string.folder_ungrouped_option)
                Toast.makeText(
                    this,
                    getString(R.string.folder_moved_count, moved, label),
                    Toast.LENGTH_SHORT
                ).show()
                clearSelection()
                loadScansAsync()
            }
        }
    }

    private fun toggleSelection(uri: Uri) {
        if (!selectedUris.remove(uri)) {
            selectedUris.add(uri)
        }
        selectionMode = selectedUris.isNotEmpty()
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun selectAll() {
        selectedUris.clear()
        for (item in adapter.currentList) {
            selectedUris.add(item.uri)
        }
        selectionMode = selectedUris.isNotEmpty()
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun clearSelection() {
        selectedUris.clear()
        selectionMode = false
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        val active = selectionMode && selectedUris.isNotEmpty()
        mImport?.isVisible = !active
        mIdCard?.isVisible = !active
        mMoveGroup?.isVisible = active
        mShare?.isVisible = active
        mDelete?.isVisible = active
        mPdfExport?.isVisible = active
        mSelectAll?.isVisible = adapter.currentList.isNotEmpty() && selectedUris.size < adapter.currentList.size
        mClearSelection?.isVisible = active

        supportActionBar?.title = when {
            active -> getString(R.string.gallery_selected_count, selectedUris.size)
            !activeGroupFilter.isNullOrEmpty() -> activeGroupFilter
            else -> getString(R.string.title_activity_gallery)
        }
    }

    private fun getOrderedSelectedItems(): List<ScanItem> {
        return adapter.currentList.filter { selectedUris.contains(it.uri) }
    }

    private fun confirmDeleteSelected() {
        val count = selectedUris.size
        if (count == 0) return
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm_title)
            .setMessage(getString(R.string.confirm_delete_multiple_text, count))
            .setPositiveButton(R.string.answer_yes) { dialog, _ ->
                dialog.dismiss()
                deleteSelectedAsync()
            }
            .setNegativeButton(R.string.answer_no, null)
            .show()
    }

    private fun deleteSelectedAsync() {
        val targets = selectedUris.toList()
        if (targets.isEmpty()) return
        ioExecutor.execute {
            val needPerm = ArrayList<Uri>()
            var anyFailed = false
            for (uri in targets) {
                when (val outcome = StorageHelper.deleteImage(applicationContext, uri)) {
                    is DeleteOutcome.Deleted -> Unit
                    is DeleteOutcome.NeedsPermission -> needPerm.add(outcome.uri)
                    is DeleteOutcome.Failed -> anyFailed = true
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (needPerm.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val pi = MediaStore.createDeleteRequest(contentResolver, needPerm)
                    deletePermissionLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    return@runOnUiThread
                }
                if (anyFailed) {
                    Toast.makeText(this, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                }
                clearSelection()
                loadScansAsync()
            }
        }
    }

    private fun openPdfExportDialogForSelected() {
        val ordered = getOrderedSelectedItems().reversed()
        if (ordered.isEmpty()) {
            Toast.makeText(this, R.string.no_files_selected, Toast.LENGTH_SHORT).show()
            return
        }
        val uris = ArrayList(ordered.map { it.uri })
        val defaultName = activeGroupFilter?.takeIf { it.isNotEmpty() }
        PdfExportDialogFragment.newInstance(uris, defaultName)
            .show(supportFragmentManager, "pdf_export_dialog")
    }

    private fun shareSelectedImages() {
        val items = getOrderedSelectedItems()
        if (items.isEmpty()) return

        if (items.size == 1) {
            val shareUri = StorageHelper.toShareableUri(this, items[0].uri)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = StorageHelper.getMimeType(this@GalleryGridActivity, items[0].uri)
                putExtra(Intent.EXTRA_STREAM, shareUri)
                clipData = ClipData.newRawUri("scan", shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_snackbar)))
        } else {
            val shareUris = ArrayList<Uri>(items.size)
            var clip: ClipData? = null
            for (item in items) {
                val u = StorageHelper.toShareableUri(this, item.uri)
                shareUris.add(u)
                if (clip == null) {
                    clip = ClipData.newRawUri("scans", u)
                } else {
                    clip.addItem(ClipData.Item(u))
                }
            }
            val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, shareUris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_snackbar)))
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_gallery, menu)
        val iconColor = ContextCompat.getColor(this, R.color.text_primary)
        val pineColor = ContextCompat.getColor(this, R.color.swiss_pine)
        val dangerColor = ContextCompat.getColor(this, R.color.swiss_danger)
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            val icon = item.icon?.mutate() ?: continue
            val tint = when (item.itemId) {
                R.id.action_pdfexport -> pineColor
                R.id.action_delete -> dangerColor
                else -> iconColor
            }
            DrawableCompat.setTint(icon, tint)
            item.icon = icon
        }
        mImport = menu.findItem(R.id.action_import_gallery)
        mIdCard = menu.findItem(R.id.action_id_card)
        mMoveGroup = menu.findItem(R.id.action_move_group)
        mShare = menu.findItem(R.id.action_share)
        mDelete = menu.findItem(R.id.action_delete)
        mPdfExport = menu.findItem(R.id.action_pdfexport)
        mSelectAll = menu.findItem(R.id.action_select_all)
        mClearSelection = menu.findItem(R.id.action_clear_selection)
        updateSelectionUi()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                if (selectionMode) clearSelection() else finish()
                true
            }
            R.id.action_import_gallery -> {
                importImagesLauncher.launch(arrayOf("image/*"))
                true
            }
            R.id.action_id_card -> {
                startActivity(Intent(this, IdCardActivity::class.java))
                true
            }
            R.id.action_move_group -> {
                promptMoveSelectedToGroup()
                true
            }
            R.id.action_share -> {
                shareSelectedImages()
                true
            }
            R.id.action_pdfexport -> {
                openPdfExportDialogForSelected()
                true
            }
            R.id.action_delete -> {
                confirmDeleteSelected()
                true
            }
            R.id.action_select_all -> {
                selectAll()
                true
            }
            R.id.action_clear_selection -> {
                clearSelection()
                true
            }
            R.id.action_about -> {
                AboutFragment().show(supportFragmentManager, "about_view")
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private class ScanThumbAdapter(
        private val isSelected: (Uri) -> Boolean,
        private val onItemClick: (Int, ScanItem) -> Unit,
        private val onItemLongClick: (Int, ScanItem) -> Unit
    ) : ListAdapter<ScanItem, ScanThumbAdapter.ThumbViewHolder>(DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.gallery_item, parent, false)
            return ThumbViewHolder(view)
        }

        override fun onBindViewHolder(holder: ThumbViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class ThumbViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val cardFrame: View = itemView.findViewById(R.id.colorSquare)
            private val image: ImageView = itemView.findViewById(R.id.gallery_image)
            private val selectedOverlay: View = itemView.findViewById(R.id.gallery_selected_overlay)
            private val selectedCheck: ImageView = itemView.findViewById(R.id.gallery_selected_check)
            private val groupBadge: TextView = itemView.findViewById(R.id.gallery_group_badge)

            init {
                itemView.setOnClickListener {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onItemClick(pos, getItem(pos))
                    }
                }
                itemView.setOnLongClickListener {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onItemLongClick(pos, getItem(pos))
                        true
                    } else {
                        false
                    }
                }
            }

            fun bind(item: ScanItem) {
                val cacheKey = "${item.uri}_${item.dateModifiedSeconds}_${item.sizeBytes}"
                image.load(item.uri) {
                    size(320, 320)
                    memoryCacheKey(cacheKey)
                    crossfade(100)
                }
                val selected = isSelected(item.uri)
                cardFrame.setBackgroundResource(
                    if (selected) R.drawable.bg_swiss_gallery_card_selected else R.drawable.bg_swiss_gallery_card
                )
                selectedOverlay.visibility = if (selected) View.VISIBLE else View.GONE
                selectedCheck.visibility = if (selected) View.VISIBLE else View.GONE
                if (item.groupName.isNotEmpty()) {
                    groupBadge.text = item.groupName
                    groupBadge.visibility = View.VISIBLE
                } else {
                    groupBadge.visibility = View.GONE
                }
            }
        }

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<ScanItem>() {
                override fun areItemsTheSame(oldItem: ScanItem, newItem: ScanItem): Boolean {
                    return oldItem.uri == newItem.uri
                }

                override fun areContentsTheSame(oldItem: ScanItem, newItem: ScanItem): Boolean {
                    return oldItem == newItem
                }
            }
        }
    }
}

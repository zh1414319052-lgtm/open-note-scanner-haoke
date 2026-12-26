package com.todobom.opennotescanner

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine
import com.todobom.opennotescanner.helpers.ScanFilterMode
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.views.CropOverlayView
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified offline review editor supporting:
 * 1) Post-capture manual 4-corner perspective adjustment + 5-preset enhancement
 * 2) Multi-photo gallery import with per-page crop & batch save
 * 3) Post-save filter re-editing on existing scanned images
 */
class ScanReviewActivity : BaseLocaleActivity() {

    private data class PageDraft(
        val sourceUri: Uri?,
        val sourceFile: File?,
        var corners01: FloatArray,
        var autoCorners01: FloatArray,
        var filterMode: ScanFilterMode,
        var brightnessDelta: Float = 0f,
        var contrastScale: Float = 1f
    )

    private lateinit var cropOverlay: CropOverlayView
    private lateinit var previewImage: ImageView
    private lateinit var progressOverlay: View
    private lateinit var pageNavRow: View
    private lateinit var pageCounterText: TextView
    private lateinit var prevPageBtn: Button
    private lateinit var nextPageBtn: Button
    private lateinit var stepToggleBtn: Button
    private lateinit var autoCropBtn: Button
    private lateinit var fullFrameBtn: Button
    private lateinit var cropActionRow: LinearLayout
    private lateinit var filterPanel: View
    private lateinit var filterChipGroup: ChipGroup
    private lateinit var brightnessSeek: SeekBar
    private lateinit var contrastSeek: SeekBar
    private lateinit var primaryActionBtn: Button

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val renderGen = AtomicInteger(0)

    private val pages = ArrayList<PageDraft>()
    private var currentIndex = 0
    private var inFilterStep = false
    private var mode = MODE_CAPTURE_SINGLE
    private var targetGroup: String? = null
    private var scanTopic: String? = null

    private var currentSourceBitmap: Bitmap? = null
    private var currentPreviewBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = true, navBarColorRes = R.color.swiss_surface)
        setContentView(R.layout.activity_scan_review)

        if (!DocumentEnhanceEngine.ensureOpenCvLoaded()) {
            Toast.makeText(this, R.string.opencv_init_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        setupSwissToolbar(getString(R.string.title_activity_review))

        val root = findViewById<View>(R.id.reviewRoot)
        val bottomDock = findViewById<View>(R.id.reviewBottomDock)
        val baseDockPadBottom = bottomDock.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, 0)
            bottomDock.setPadding(
                bottomDock.paddingLeft,
                bottomDock.paddingTop,
                bottomDock.paddingRight,
                baseDockPadBottom + bars.bottom
            )
            insets
        }

        cropOverlay = findViewById(R.id.cropOverlayView)
        previewImage = findViewById(R.id.filterPreviewImage)
        progressOverlay = findViewById(R.id.reviewProgressOverlay)
        pageNavRow = findViewById(R.id.reviewPageNavRow)
        pageCounterText = findViewById(R.id.reviewPageCounter)
        prevPageBtn = findViewById(R.id.reviewPrevPageBtn)
        nextPageBtn = findViewById(R.id.reviewNextPageBtn)
        stepToggleBtn = findViewById(R.id.reviewStepToggleBtn)
        autoCropBtn = findViewById(R.id.reviewAutoCropBtn)
        fullFrameBtn = findViewById(R.id.reviewFullFrameBtn)
        cropActionRow = findViewById(R.id.reviewCropActions)
        filterPanel = findViewById(R.id.reviewFilterPanel)
        filterChipGroup = findViewById(R.id.reviewFilterChips)
        brightnessSeek = findViewById(R.id.reviewBrightnessSeek)
        contrastSeek = findViewById(R.id.reviewContrastSeek)
        primaryActionBtn = findViewById(R.id.reviewPrimaryActionBtn)

        mode = intent.getIntExtra(EXTRA_MODE, MODE_CAPTURE_SINGLE)
        targetGroup = intent.getStringExtra(EXTRA_TARGET_GROUP)
        scanTopic = intent.getStringExtra(EXTRA_SCAN_TOPIC)
        val defaultFilter = ScanFilterMode.fromPrefValue(
            intent.getStringExtra(EXTRA_DEFAULT_FILTER)
                ?: PreferenceManager.getDefaultSharedPreferences(this)
                    .getString("default_filter_mode", ScanFilterMode.SHADOW_FREE.prefValue)
        )

        setupControls()
        initPagesFromIntent(defaultFilter)
    }

    private fun setupControls() {
        prevPageBtn.setOnClickListener {
            saveCurrentCornerState()
            if (currentIndex > 0) {
                currentIndex--
                loadCurrentPage()
            }
        }
        nextPageBtn.setOnClickListener {
            saveCurrentCornerState()
            if (currentIndex < pages.lastIndex) {
                currentIndex++
                loadCurrentPage()
            }
        }

        autoCropBtn.setOnClickListener {
            pages.getOrNull(currentIndex)?.let { p ->
                p.corners01 = p.autoCorners01.copyOf()
                cropOverlay.setCorners(p.corners01)
            }
        }

        fullFrameBtn.setOnClickListener {
            pages.getOrNull(currentIndex)?.let { p ->
                p.corners01 = DocumentEnhanceEngine.fullFrameCorners()
                cropOverlay.setCorners(p.corners01)
            }
        }

        stepToggleBtn.setOnClickListener {
            if (mode == MODE_FILTER_REEDIT) return@setOnClickListener
            saveCurrentCornerState()
            inFilterStep = !inFilterStep
            updateStepUi()
            if (inFilterStep) {
                renderFilteredPreviewAsync()
            }
        }

        filterChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val checked = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val page = pages.getOrNull(currentIndex) ?: return@setOnCheckedStateChangeListener
            page.filterMode = chipIdToFilter(checked)
            if (inFilterStep) {
                renderFilteredPreviewAsync()
            }
        }

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val page = pages.getOrNull(currentIndex) ?: return
                page.brightnessDelta = (brightnessSeek.progress - 50) * 1.2f
                page.contrastScale = 0.6f + (contrastSeek.progress / 100f) * 0.9f
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (inFilterStep) renderFilteredPreviewAsync()
            }
        }
        brightnessSeek.setOnSeekBarChangeListener(seekListener)
        contrastSeek.setOnSeekBarChangeListener(seekListener)

        primaryActionBtn.setOnClickListener {
            saveCurrentCornerState()
            if (!inFilterStep && mode != MODE_FILTER_REEDIT) {
                inFilterStep = true
                updateStepUi()
                renderFilteredPreviewAsync()
            } else {
                onSaveRequested()
            }
        }
    }

    private fun initPagesFromIntent(defaultFilter: ScanFilterMode) {
        progressOverlay.visibility = View.VISIBLE
        ioExecutor.execute {
            val loaded = ArrayList<PageDraft>()
            when (mode) {
                MODE_CAPTURE_SINGLE -> {
                    val filePath = intent.getStringExtra(EXTRA_TEMP_FILE_PATH)
                    val tempFile = filePath?.let { File(it) }
                    if (tempFile != null && tempFile.isFile) {
                        val bmp = DocumentEnhanceEngine.decodeFileToUprightBitmap(tempFile, 1280)
                        val corners = if (bmp != null) {
                            val mat = DocumentEnhanceEngine.bitmapToBgrMat(bmp)
                            try {
                                DocumentEnhanceEngine.detectNormalizedCorners(mat)
                            } finally {
                                mat.release()
                                bmp.recycle()
                            }
                        } else {
                            DocumentEnhanceEngine.defaultMarginCorners()
                        }
                        loaded.add(PageDraft(null, tempFile, corners.copyOf(), corners, defaultFilter))
                    }
                }
                MODE_IMPORT_MULTI -> {
                    val uris = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_INPUT_URIS, Uri::class.java)
                        ?: arrayListOf()
                    for (u in uris) {
                        val bmp = DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, u, 960)
                        val corners = if (bmp != null) {
                            val mat = DocumentEnhanceEngine.bitmapToBgrMat(bmp)
                            try {
                                DocumentEnhanceEngine.detectNormalizedCorners(mat)
                            } finally {
                                mat.release()
                                bmp.recycle()
                            }
                        } else {
                            DocumentEnhanceEngine.defaultMarginCorners()
                        }
                        loaded.add(PageDraft(u, null, corners.copyOf(), corners, defaultFilter))
                    }
                }
                MODE_FILTER_REEDIT -> {
                    val uri = IntentCompat.getParcelableExtra(intent, EXTRA_EDIT_URI, Uri::class.java)
                    if (uri != null) {
                        val full = DocumentEnhanceEngine.fullFrameCorners()
                        loaded.add(PageDraft(uri, null, full.copyOf(), full, defaultFilter))
                    }
                }
            }

            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (loaded.isEmpty()) {
                    Toast.makeText(this, R.string.image_save_failed, Toast.LENGTH_SHORT).show()
                    finish()
                    return@runOnUiThread
                }
                pages.clear()
                pages.addAll(loaded)
                currentIndex = 0
                inFilterStep = (mode == MODE_FILTER_REEDIT)
                pageNavRow.visibility = if (pages.size > 1) View.VISIBLE else View.GONE
                loadCurrentPage()
            }
        }
    }

    private fun saveCurrentCornerState() {
        val page = pages.getOrNull(currentIndex) ?: return
        if (!inFilterStep) {
            page.corners01 = cropOverlay.getNormalizedCorners()
        }
    }

    private fun loadCurrentPage() {
        val page = pages.getOrNull(currentIndex) ?: return
        pageCounterText.text = getString(R.string.page_position_format, currentIndex + 1, pages.size)
        prevPageBtn.isEnabled = currentIndex > 0
        nextPageBtn.isEnabled = currentIndex < pages.lastIndex

        findViewById<Chip>(filterToChipId(page.filterMode))?.isChecked = true
        brightnessSeek.progress = (50 + (page.brightnessDelta / 1.2f)).toInt().coerceIn(0, 100)
        contrastSeek.progress = (((page.contrastScale - 0.6f) / 0.9f) * 100f).toInt().coerceIn(0, 100)

        progressOverlay.visibility = View.VISIBLE
        val gen = renderGen.incrementAndGet()
        ioExecutor.execute {
            val bmp = when {
                page.sourceFile != null -> DocumentEnhanceEngine.decodeFileToUprightBitmap(page.sourceFile, 1600)
                page.sourceUri != null -> DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, page.sourceUri, 1600)
                else -> null
            }
            runOnUiThread {
                if (gen != renderGen.get() || isFinishing || isDestroyed) {
                    bmp?.recycle()
                    return@runOnUiThread
                }
                progressOverlay.visibility = View.GONE
                val old = currentSourceBitmap
                currentSourceBitmap = bmp
                cropOverlay.setBitmapAndCorners(bmp, page.corners01)
                old?.recycle()
                updateStepUi()
                if (inFilterStep) {
                    renderFilteredPreviewAsync()
                }
            }
        }
    }

    private fun updateStepUi() {
        if (inFilterStep) {
            cropOverlay.visibility = View.GONE
            cropActionRow.visibility = View.GONE
            previewImage.visibility = View.VISIBLE
            filterPanel.visibility = View.VISIBLE
            stepToggleBtn.visibility = if (mode == MODE_FILTER_REEDIT) View.GONE else View.VISIBLE
            stepToggleBtn.setText(R.string.review_back_to_crop)
            primaryActionBtn.text = if (pages.size > 1) {
                getString(R.string.review_save_all, pages.size)
            } else {
                getString(R.string.review_save_scan)
            }
        } else {
            cropOverlay.visibility = View.VISIBLE
            cropActionRow.visibility = View.VISIBLE
            previewImage.visibility = View.GONE
            filterPanel.visibility = View.GONE
            stepToggleBtn.visibility = View.GONE
            primaryActionBtn.setText(R.string.review_next_filter)
        }
    }

    private fun renderFilteredPreviewAsync() {
        val page = pages.getOrNull(currentIndex) ?: return
        val srcBmp = currentSourceBitmap ?: return
        if (srcBmp.isRecycled) return

        val corners = page.corners01.copyOf()
        val filter = page.filterMode
        val bright = page.brightnessDelta
        val contrast = page.contrastScale
        val gen = renderGen.incrementAndGet()
        progressOverlay.visibility = View.VISIBLE

        ioExecutor.execute {
            var bgr: org.opencv.core.Mat? = null
            var warped: org.opencv.core.Mat? = null
            var enhanced: org.opencv.core.Mat? = null
            var outBmp: Bitmap? = null
            try {
                bgr = DocumentEnhanceEngine.bitmapToBgrMat(srcBmp)
                warped = DocumentEnhanceEngine.warpPerspectiveNormalized(bgr, corners)
                enhanced = DocumentEnhanceEngine.applyFilter(warped, filter, bright, contrast)
                outBmp = DocumentEnhanceEngine.bgrMatToBitmap(enhanced)
            } finally {
                enhanced?.release()
                warped?.release()
                bgr?.release()
            }
            runOnUiThread {
                if (gen != renderGen.get() || isFinishing || isDestroyed) {
                    outBmp?.recycle()
                    return@runOnUiThread
                }
                progressOverlay.visibility = View.GONE
                val old = currentPreviewBitmap
                currentPreviewBitmap = outBmp
                previewImage.setImageBitmap(outBmp)
                old?.recycle()
            }
        }
    }

    private fun onSaveRequested() {
        if (mode == MODE_FILTER_REEDIT) {
            AlertDialog.Builder(this)
                .setTitle(R.string.save_mode_title)
                .setMessage(R.string.save_mode_message)
                .setPositiveButton(R.string.save_as_new_copy) { _, _ -> commitAllPagesAsync(overwriteExisting = false) }
                .setNeutralButton(R.string.save_overwrite_original) { _, _ -> commitAllPagesAsync(overwriteExisting = true) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            commitAllPagesAsync(overwriteExisting = false)
        }
    }

    private fun commitAllPagesAsync(overwriteExisting: Boolean) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val isPng = prefs.getBoolean("save_png", false)
        val snapshot = pages.map { it.copy(corners01 = it.corners01.copyOf()) }

        // Remember user's preferred filter mode for next capture
        snapshot.lastOrNull()?.let {
            prefs.edit().putString("default_filter_mode", it.filterMode.prefValue).apply()
        }

        progressOverlay.visibility = View.VISIBLE
        primaryActionBtn.isEnabled = false

        ioExecutor.execute {
            val savedUris = ArrayList<Uri>()
            for (page in snapshot) {
                var fullBmp: Bitmap? = null
                var bgr: org.opencv.core.Mat? = null
                var warped: org.opencv.core.Mat? = null
                var enhanced: org.opencv.core.Mat? = null
                try {
                    fullBmp = when {
                        page.sourceFile != null -> DocumentEnhanceEngine.decodeFileToUprightBitmap(page.sourceFile, 0)
                        page.sourceUri != null -> DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, page.sourceUri, 0)
                        else -> null
                    } ?: continue

                    bgr = DocumentEnhanceEngine.bitmapToBgrMat(fullBmp)
                    warped = DocumentEnhanceEngine.warpPerspectiveNormalized(bgr, page.corners01)
                    enhanced = DocumentEnhanceEngine.applyFilter(
                        warped,
                        page.filterMode,
                        page.brightnessDelta,
                        page.contrastScale
                    )
                    val encoded = DocumentEnhanceEngine.encodeBgrMat(enhanced, isPng, 92) ?: continue

                    if (overwriteExisting && page.sourceUri != null) {
                        val ok = StorageHelper.overwriteImageBytes(applicationContext, page.sourceUri, encoded, isPng)
                        if (ok) savedUris.add(page.sourceUri)
                    } else {
                        val uri = StorageHelper.saveScannedImage(
                            applicationContext,
                            encoded,
                            isPng,
                            scanTopic,
                            targetGroup
                        )
                        if (uri != null) savedUris.add(uri)
                    }
                } finally {
                    enhanced?.release()
                    warped?.release()
                    bgr?.release()
                    fullBmp?.recycle()
                    page.sourceFile?.delete()
                }
            }

            runOnUiThread {
                progressOverlay.visibility = View.GONE
                primaryActionBtn.isEnabled = true
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedUris.isEmpty()) {
                    Toast.makeText(this, R.string.image_save_failed, Toast.LENGTH_LONG).show()
                    setResult(Activity.RESULT_CANCELED)
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.review_saved_count, savedUris.size),
                        Toast.LENGTH_SHORT
                    ).show()
                    val data = Intent().apply {
                        putParcelableArrayListExtra(EXTRA_SAVED_URIS, savedUris)
                    }
                    setResult(Activity.RESULT_OK, data)
                    finish()
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (pages.size > 1) {
            menu.add(0, MENU_APPLY_FILTER_ALL, 0, R.string.review_apply_filter_all)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                cleanupTempFiles()
                setResult(Activity.RESULT_CANCELED)
                finish()
                true
            }
            MENU_APPLY_FILTER_ALL -> {
                val cur = pages.getOrNull(currentIndex)
                if (cur != null) {
                    pages.forEach {
                        it.filterMode = cur.filterMode
                        it.brightnessDelta = cur.brightnessDelta
                        it.contrastScale = cur.contrastScale
                    }
                    Toast.makeText(this, R.string.review_filter_applied_all, Toast.LENGTH_SHORT).show()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun cleanupTempFiles() {
        for (p in pages) {
            p.sourceFile?.delete()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
        currentSourceBitmap?.recycle()
        currentSourceBitmap = null
        currentPreviewBitmap?.recycle()
        currentPreviewBitmap = null
    }

    private fun chipIdToFilter(id: Int): ScanFilterMode = when (id) {
        R.id.chipFilterShadowFree -> ScanFilterMode.SHADOW_FREE
        R.id.chipFilterGrayscale -> ScanFilterMode.GRAYSCALE
        R.id.chipFilterBw -> ScanFilterMode.BW_DOCUMENT
        R.id.chipFilterVivid -> ScanFilterMode.COLOR_VIVID
        else -> ScanFilterMode.ORIGINAL
    }

    private fun filterToChipId(mode: ScanFilterMode): Int = when (mode) {
        ScanFilterMode.SHADOW_FREE -> R.id.chipFilterShadowFree
        ScanFilterMode.GRAYSCALE -> R.id.chipFilterGrayscale
        ScanFilterMode.BW_DOCUMENT -> R.id.chipFilterBw
        ScanFilterMode.COLOR_VIVID -> R.id.chipFilterVivid
        ScanFilterMode.ORIGINAL -> R.id.chipFilterOriginal
    }

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_TEMP_FILE_PATH = "extra_temp_file_path"
        const val EXTRA_INPUT_URIS = "extra_input_uris"
        const val EXTRA_EDIT_URI = "extra_edit_uri"
        const val EXTRA_TARGET_GROUP = "extra_target_group"
        const val EXTRA_SCAN_TOPIC = "extra_scan_topic"
        const val EXTRA_DEFAULT_FILTER = "extra_default_filter"
        const val EXTRA_SAVED_URIS = "extra_saved_uris"

        const val MODE_CAPTURE_SINGLE = 1
        const val MODE_IMPORT_MULTI = 2
        const val MODE_FILTER_REEDIT = 3
        private const val MENU_APPLY_FILTER_ALL = 1001
    }
}

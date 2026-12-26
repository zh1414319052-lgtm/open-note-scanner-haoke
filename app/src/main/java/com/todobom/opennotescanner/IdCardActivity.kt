package com.todobom.opennotescanner

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine
import com.todobom.opennotescanner.helpers.ScanFilterMode
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.helpers.WatermarkHelper
import com.todobom.opennotescanner.views.PdfExportDialogFragment
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/**
 * Offline Dual-Side ID Card A4 Collage with optional custom anti-theft watermark.
 */
class IdCardActivity : BaseLocaleActivity() {

    private lateinit var frontImage: ImageView
    private lateinit var backImage: ImageView
    private lateinit var a4PreviewImage: ImageView
    private lateinit var filterChips: ChipGroup
    private lateinit var watermarkSwitch: SwitchCompat
    private lateinit var watermarkInput: EditText
    private lateinit var watermarkAlphaSeek: SeekBar
    private lateinit var saveImageBtn: Button
    private lateinit var exportPdfBtn: Button
    private lateinit var progressOverlay: View

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var frontBitmap: Bitmap? = null
    private var backBitmap: Bitmap? = null
    private var composedA4Bitmap: Bitmap? = null
    private var filterMode: ScanFilterMode = ScanFilterMode.SHADOW_FREE
    private var pickingFront = true
    private var cameraTempUri: Uri? = null

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            loadSideImageAsync(uri, pickingFront)
        }
    }

    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = cameraTempUri
        cameraTempUri = null
        if (ok && uri != null) {
            loadSideImageAsync(uri, pickingFront)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = false, navBarColorRes = R.color.swiss_bg)
        setContentView(R.layout.activity_id_card)

        DocumentEnhanceEngine.ensureOpenCvLoaded()

        setupSwissToolbar(getString(R.string.title_activity_id_card))

        val root = findViewById<View>(R.id.idCardRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        frontImage = findViewById(R.id.idFrontPreview)
        backImage = findViewById(R.id.idBackPreview)
        a4PreviewImage = findViewById(R.id.idA4Preview)
        filterChips = findViewById(R.id.idFilterChips)
        watermarkSwitch = findViewById(R.id.idWatermarkSwitch)
        watermarkInput = findViewById(R.id.idWatermarkInput)
        watermarkAlphaSeek = findViewById(R.id.idWatermarkAlphaSeek)
        saveImageBtn = findViewById(R.id.idSaveImageBtn)
        exportPdfBtn = findViewById(R.id.idExportPdfBtn)
        progressOverlay = findViewById(R.id.idProgressOverlay)

        watermarkInput.setText(getString(R.string.watermark_default_text))

        findViewById<Button>(R.id.idFrontCameraBtn).setOnClickListener { launchCameraForSide(true) }
        findViewById<Button>(R.id.idFrontGalleryBtn).setOnClickListener {
            pickingFront = true
            pickImageLauncher.launch("image/*")
        }
        findViewById<Button>(R.id.idBackCameraBtn).setOnClickListener { launchCameraForSide(false) }
        findViewById<Button>(R.id.idBackGalleryBtn).setOnClickListener {
            pickingFront = false
            pickImageLauncher.launch("image/*")
        }

        findViewById<Chip>(R.id.idWatermarkPresetChip).setOnClickListener {
            watermarkSwitch.isChecked = true
            watermarkInput.setText(getString(R.string.watermark_default_text))
            regenerateA4PreviewAsync()
        }

        filterChips.setOnCheckedStateChangeListener { _, checkedIds ->
            filterMode = when (checkedIds.firstOrNull()) {
                R.id.idChipGrayscale -> ScanFilterMode.GRAYSCALE
                R.id.idChipOriginal -> ScanFilterMode.ORIGINAL
                else -> ScanFilterMode.SHADOW_FREE
            }
            regenerateA4PreviewAsync()
        }

        watermarkSwitch.setOnCheckedChangeListener { _, _ -> regenerateA4PreviewAsync() }
        watermarkAlphaSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (watermarkSwitch.isChecked) regenerateA4PreviewAsync()
            }
        })

        findViewById<Button>(R.id.idRefreshPreviewBtn).setOnClickListener {
            regenerateA4PreviewAsync()
        }

        saveImageBtn.setOnClickListener { saveComposedA4Async(openPdfAfter = false) }
        exportPdfBtn.setOnClickListener { saveComposedA4Async(openPdfAfter = true) }
    }

    private fun launchCameraForSide(isFront: Boolean) {
        pickingFront = isFront
        try {
            val tmp = File.createTempFile(if (isFront) "id_front_" else "id_back_", ".jpg", cacheDir)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", tmp)
            cameraTempUri = uri
            takePhotoLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.camera_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadSideImageAsync(uri: Uri, isFront: Boolean) {
        progressOverlay.visibility = View.VISIBLE
        ioExecutor.execute {
            val raw = DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, uri, 1400)
            val cropped = if (raw != null && DocumentEnhanceEngine.ensureOpenCvLoaded()) {
                val mat = DocumentEnhanceEngine.bitmapToBgrMat(raw)
                try {
                    val corners = DocumentEnhanceEngine.detectNormalizedCorners(mat)
                    // Only warp if a real card contour (not fallback margin) was detected
                    val isFallback = corners.contentEquals(DocumentEnhanceEngine.defaultMarginCorners())
                    if (!isFallback) {
                        val warped = DocumentEnhanceEngine.warpPerspectiveNormalized(mat, corners)
                        try {
                            DocumentEnhanceEngine.bgrMatToBitmap(warped)
                        } finally {
                            warped.release()
                            raw.recycle()
                        }
                    } else {
                        raw
                    }
                } finally {
                    mat.release()
                }
            } else {
                raw
            }

            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed || cropped == null) return@runOnUiThread
                if (isFront) {
                    val old = frontBitmap
                    frontBitmap = cropped
                    frontImage.setImageBitmap(cropped)
                    old?.recycle()
                } else {
                    val old = backBitmap
                    backBitmap = cropped
                    backImage.setImageBitmap(cropped)
                    old?.recycle()
                }
                if (frontBitmap != null && backBitmap != null) {
                    regenerateA4PreviewAsync()
                }
            }
        }
    }

    private fun regenerateA4PreviewAsync() {
        val f = frontBitmap ?: return
        val b = backBitmap ?: return
        if (f.isRecycled || b.isRecycled) return

        val wmText = if (watermarkSwitch.isChecked) watermarkInput.text?.toString() else null
        val wmAlpha = (10 + watermarkAlphaSeek.progress * 0.6f) / 100f
        val modeSnapshot = filterMode
        progressOverlay.visibility = View.VISIBLE

        ioExecutor.execute {
            val composed = WatermarkHelper.composeIdCardA4Bitmap(f, b, modeSnapshot, wmText, wmAlpha)
            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed) {
                    composed.recycle()
                    return@runOnUiThread
                }
                val old = composedA4Bitmap
                composedA4Bitmap = composed
                a4PreviewImage.setImageBitmap(composed)
                a4PreviewImage.visibility = View.VISIBLE
                old?.recycle()
            }
        }
    }

    private fun saveComposedA4Async(openPdfAfter: Boolean) {
        val f = frontBitmap
        val b = backBitmap
        if (f == null || b == null) {
            Toast.makeText(this, R.string.id_card_need_both_sides, Toast.LENGTH_SHORT).show()
            return
        }
        val wmText = if (watermarkSwitch.isChecked) watermarkInput.text?.toString() else null
        val wmAlpha = (10 + watermarkAlphaSeek.progress * 0.6f) / 100f
        val modeSnapshot = filterMode
        val isPng = PreferenceManager.getDefaultSharedPreferences(this).getBoolean("save_png", false)

        progressOverlay.visibility = View.VISIBLE
        ioExecutor.execute {
            val composed = WatermarkHelper.composeIdCardA4Bitmap(f, b, modeSnapshot, wmText, wmAlpha)
            val savedUri = try {
                val baos = ByteArrayOutputStream()
                val fmt = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                composed.compress(fmt, if (isPng) 100 else 92, baos)
                StorageHelper.saveScannedImage(
                    applicationContext,
                    baos.toByteArray(),
                    isPng,
                    "IDCard-A4",
                    null
                )
            } finally {
                composed.recycle()
            }

            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedUri == null) {
                    Toast.makeText(this, R.string.image_save_failed, Toast.LENGTH_LONG).show()
                } else if (openPdfAfter) {
                    PdfExportDialogFragment.newInstance(arrayListOf(savedUri), "IDCard-A4")
                        .show(supportFragmentManager, "pdf_export_dialog")
                } else {
                    Toast.makeText(this, R.string.id_card_saved_success, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
        frontBitmap?.recycle()
        backBitmap?.recycle()
        composedA4Bitmap?.recycle()
    }
}

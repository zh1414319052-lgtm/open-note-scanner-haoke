package com.todobom.opennotescanner

import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.views.RedactOverlayView
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Offline Privacy Redaction (Mosaic / Solid Blackout), Free Crop, and Custom Watermark editor.
 */
class PrivacyEditActivity : BaseLocaleActivity() {

    private lateinit var overlayView: RedactOverlayView
    private lateinit var toolChips: ChipGroup
    private lateinit var brushPanel: View
    private lateinit var brushSizeSeek: SeekBar
    private lateinit var watermarkPanel: View
    private lateinit var watermarkInput: EditText
    private lateinit var watermarkAlphaSeek: SeekBar
    private lateinit var progressOverlay: View

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var sourceUri: Uri? = null
    private var previewBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = true, navBarColorRes = R.color.swiss_surface)
        setContentView(R.layout.activity_privacy_edit)

        setupSwissToolbar(getString(R.string.title_activity_privacy_edit))

        val root = findViewById<View>(R.id.privacyRoot)
        val bottomDock = findViewById<View>(R.id.privacyBottomDock)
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

        sourceUri = IntentCompat.getParcelableExtra(intent, EXTRA_IMAGE_URI, Uri::class.java)
        if (sourceUri == null) {
            finish()
            return
        }

        overlayView = findViewById(R.id.redactOverlayView)
        toolChips = findViewById(R.id.privacyToolChips)
        brushPanel = findViewById(R.id.privacyBrushPanel)
        brushSizeSeek = findViewById(R.id.privacyBrushSizeSeek)
        watermarkPanel = findViewById(R.id.privacyWatermarkPanel)
        watermarkInput = findViewById(R.id.privacyWatermarkInput)
        watermarkAlphaSeek = findViewById(R.id.privacyWatermarkAlphaSeek)
        progressOverlay = findViewById(R.id.privacyProgressOverlay)

        toolChips.setOnCheckedStateChangeListener { _, checkedIds ->
            val mode = when (checkedIds.firstOrNull()) {
                R.id.chipToolBlackout -> RedactOverlayView.ToolMode.BLACKOUT
                R.id.chipToolCrop -> RedactOverlayView.ToolMode.FREE_CROP
                R.id.chipToolWatermark -> RedactOverlayView.ToolMode.WATERMARK
                else -> RedactOverlayView.ToolMode.MOSAIC
            }
            overlayView.toolMode = mode
            brushPanel.visibility = if (mode == RedactOverlayView.ToolMode.MOSAIC || mode == RedactOverlayView.ToolMode.BLACKOUT) {
                View.VISIBLE
            } else {
                View.GONE
            }
            watermarkPanel.visibility = if (mode == RedactOverlayView.ToolMode.WATERMARK) View.VISIBLE else View.GONE
        }

        brushSizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                overlayView.brushRadiusNorm = 0.015f + (progress / 100f) * 0.055f
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        watermarkInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                overlayView.watermarkText = s?.toString().orEmpty()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        findViewById<Chip>(R.id.privacyWatermarkPreset).setOnClickListener {
            watermarkInput.setText(getString(R.string.watermark_default_text))
        }

        watermarkAlphaSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                overlayView.watermarkAlpha = (10 + progress * 0.6f) / 100f
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        findViewById<Button>(R.id.privacyUndoBtn).setOnClickListener { overlayView.undoStroke() }
        findViewById<Button>(R.id.privacyResetBtn).setOnClickListener {
            watermarkInput.setText("")
            overlayView.resetAll()
        }
        findViewById<Button>(R.id.privacySaveBtn).setOnClickListener { promptSaveChoice() }

        loadPreviewAsync()
    }

    private fun loadPreviewAsync() {
        val uri = sourceUri ?: return
        progressOverlay.visibility = View.VISIBLE
        ioExecutor.execute {
            val bmp = DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, uri, 1600)
            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed) {
                    bmp?.recycle()
                    return@runOnUiThread
                }
                if (bmp == null) {
                    Toast.makeText(this, R.string.image_save_failed, Toast.LENGTH_SHORT).show()
                    finish()
                    return@runOnUiThread
                }
                previewBitmap = bmp
                overlayView.setBitmap(bmp)
            }
        }
    }

    private fun promptSaveChoice() {
        AlertDialog.Builder(this)
            .setTitle(R.string.save_mode_title)
            .setMessage(R.string.save_mode_message)
            .setPositiveButton(R.string.save_as_new_copy) { _, _ -> saveEditedAsync(overwrite = false) }
            .setNeutralButton(R.string.save_overwrite_original) { _, _ -> saveEditedAsync(overwrite = true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveEditedAsync(overwrite: Boolean) {
        val uri = sourceUri ?: return
        val isPng = StorageHelper.isPngUri(this, uri)
        progressOverlay.visibility = View.VISIBLE

        ioExecutor.execute {
            var fullRes: Bitmap? = null
            var rendered: Bitmap? = null
            var success = false
            try {
                fullRes = DocumentEnhanceEngine.decodeUriToUprightBitmap(applicationContext, uri, 0)
                if (fullRes != null) {
                    rendered = overlayView.renderFinalBitmap(fullRes)
                    val baos = ByteArrayOutputStream()
                    val fmt = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    rendered.compress(fmt, if (isPng) 100 else 93, baos)
                    val bytes = baos.toByteArray()
                    success = if (overwrite) {
                        StorageHelper.overwriteImageBytes(applicationContext, uri, bytes, isPng)
                    } else {
                        StorageHelper.saveScannedImage(applicationContext, bytes, isPng, "Edited", null) != null
                    }
                }
            } finally {
                rendered?.recycle()
                fullRes?.recycle()
            }

            runOnUiThread {
                progressOverlay.visibility = View.GONE
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (success) {
                    Toast.makeText(this, R.string.privacy_save_success, Toast.LENGTH_SHORT).show()
                    setResult(Activity.RESULT_OK)
                    finish()
                } else {
                    Toast.makeText(this, R.string.image_save_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean = true

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor.shutdown()
        previewBitmap?.recycle()
        previewBitmap = null
    }

    companion object {
        const val EXTRA_IMAGE_URI = "extra_image_uri"
    }
}

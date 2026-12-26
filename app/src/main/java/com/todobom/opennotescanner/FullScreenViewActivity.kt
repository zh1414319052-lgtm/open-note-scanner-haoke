package com.todobom.opennotescanner

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.viewpager.widget.ViewPager
import coil.imageLoader
import coil.memory.MemoryCache
import com.todobom.opennotescanner.helpers.AboutFragment
import com.todobom.opennotescanner.helpers.DeleteOutcome
import com.todobom.opennotescanner.helpers.RotateOutcome
import com.todobom.opennotescanner.helpers.ScanItem
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.views.OcrResultDialogFragment
import com.todobom.opennotescanner.views.PdfExportDialogFragment
import com.todobom.opennotescanner.views.TagEditorFragment
import java.util.concurrent.Executors

class FullScreenViewActivity : BaseLocaleActivity() {

    private lateinit var mAdapter: FullScreenImageAdapter
    private lateinit var mViewPager: ViewPager
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var progressDialog: AlertDialog? = null
    private var pendingRotateUri: Uri? = null
    private var initialPosition = 0
    private var filterGroup: String? = null

    private val deletePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            reloadScansAsync(mViewPager.currentItem)
        }
    }

    private val writePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = pendingRotateUri
        pendingRotateUri = null
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            performRotateAsync(uri)
        }
    }

    private val editImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            imageLoader.memoryCache?.clear()
            reloadScansAsync(mViewPager.currentItem)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = true, navBarColorRes = R.color.viewer_background)
        setContentView(R.layout.activity_fullscreen_view)
        setupSwissToolbar(getString(R.string.title_activity_full_image))

        val root = findViewById<View>(R.id.fullscreenRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.viewerActionOcr).setOnClickListener {
            currentItemOrNull()?.let {
                OcrResultDialogFragment.newInstance(it.uri)
                    .show(supportFragmentManager, "ocr_result_dialog")
            }
        }
        findViewById<View>(R.id.viewerActionFilter).setOnClickListener {
            currentItemOrNull()?.let {
                val intent = Intent(this, ScanReviewActivity::class.java).apply {
                    putExtra(ScanReviewActivity.EXTRA_MODE, ScanReviewActivity.MODE_FILTER_REEDIT)
                    putExtra(ScanReviewActivity.EXTRA_EDIT_URI, it.uri)
                }
                editImageLauncher.launch(intent)
            }
        }
        findViewById<View>(R.id.viewerActionPrivacy).setOnClickListener {
            currentItemOrNull()?.let {
                val intent = Intent(this, PrivacyEditActivity::class.java).apply {
                    putExtra(PrivacyEditActivity.EXTRA_IMAGE_URI, it.uri)
                }
                editImageLauncher.launch(intent)
            }
        }
        findViewById<View>(R.id.viewerActionPdf).setOnClickListener {
            currentItemOrNull()?.let {
                PdfExportDialogFragment.newInstance(arrayListOf(it.uri), it.displayName.substringBeforeLast('.'))
                    .show(supportFragmentManager, "pdf_export_dialog")
            }
        }
        findViewById<View>(R.id.viewerActionShare).setOnClickListener {
            shareImage()
        }

        mViewPager = findViewById(R.id.pager)
        initialPosition = intent.getIntExtra("position", 0)
        filterGroup = if (intent.hasExtra(EXTRA_FILTER_GROUP)) {
            intent.getStringExtra(EXTRA_FILTER_GROUP)
        } else {
            null
        }
        mAdapter = FullScreenImageAdapter(this, ArrayList())
        mViewPager.adapter = mAdapter

        mViewPager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                updateTitle()
            }
        })

        reloadScansAsync(initialPosition)
    }

    override fun onDestroy() {
        super.onDestroy()
        progressDialog?.dismiss()
        progressDialog = null
        ioExecutor.shutdown()
    }

    private fun reloadScansAsync(desiredPosition: Int) {
        ioExecutor.execute {
            val items = StorageHelper.queryScannedImages(applicationContext, filterGroup)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (items.isEmpty()) {
                    finish()
                    return@runOnUiThread
                }
                mAdapter = FullScreenImageAdapter(this, items)
                mViewPager.adapter = mAdapter
                val clamped = desiredPosition.coerceIn(0, items.size - 1)
                mViewPager.setCurrentItem(clamped, false)
                updateTitle()
            }
        }
    }

    private fun currentItemOrNull(): ScanItem? {
        if (mAdapter.count == 0) return null
        val idx = mViewPager.currentItem.coerceIn(0, mAdapter.count - 1)
        return mAdapter.getItem(idx)
    }

    private fun updateTitle() {
        val count = mAdapter.count
        supportActionBar?.title = if (count > 0) {
            getString(R.string.page_position_format, mViewPager.currentItem + 1, count)
        } else {
            getString(R.string.title_activity_full_image)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_imagepager, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            R.id.action_ocr -> {
                currentItemOrNull()?.let {
                    OcrResultDialogFragment.newInstance(it.uri)
                        .show(supportFragmentManager, "ocr_result_dialog")
                }
                true
            }
            R.id.action_filter_reedit -> {
                currentItemOrNull()?.let {
                    val intent = Intent(this, ScanReviewActivity::class.java).apply {
                        putExtra(ScanReviewActivity.EXTRA_MODE, ScanReviewActivity.MODE_FILTER_REEDIT)
                        putExtra(ScanReviewActivity.EXTRA_EDIT_URI, it.uri)
                    }
                    editImageLauncher.launch(intent)
                }
                true
            }
            R.id.action_privacy_edit -> {
                currentItemOrNull()?.let {
                    val intent = Intent(this, PrivacyEditActivity::class.java).apply {
                        putExtra(PrivacyEditActivity.EXTRA_IMAGE_URI, it.uri)
                    }
                    editImageLauncher.launch(intent)
                }
                true
            }
            R.id.action_rotate -> {
                currentItemOrNull()?.let { performRotateAsync(it.uri) }
                true
            }
            R.id.action_tag -> {
                tagImage()
                true
            }
            R.id.action_pdfexport -> {
                currentItemOrNull()?.let {
                    PdfExportDialogFragment.newInstance(arrayListOf(it.uri), it.displayName.substringBeforeLast('.'))
                        .show(supportFragmentManager, "pdf_export_dialog")
                }
                true
            }
            R.id.action_share -> {
                shareImage()
                true
            }
            R.id.action_delete -> {
                confirmDeleteCurrent()
                true
            }
            R.id.action_about -> {
                AboutFragment().show(supportFragmentManager, "about_view")
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun performRotateAsync(uri: Uri) {
        val currentIndex = mViewPager.currentItem
        val currentScan = currentItemOrNull()
        showProgressDialog(getString(R.string.image_rotate_in_progress))

        ioExecutor.execute {
            val outcome = StorageHelper.rotateImageClockwise90(applicationContext, uri)
            runOnUiThread {
                dismissProgressDialog()
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    is RotateOutcome.Rotated -> {
                        currentScan?.let {
                            val key = "${it.uri}_${it.dateModifiedSeconds}_${it.sizeBytes}"
                            imageLoader.memoryCache?.remove(MemoryCache.Key(key))
                        }
                        imageLoader.memoryCache?.clear()
                        Toast.makeText(this, R.string.image_rotate_success, Toast.LENGTH_SHORT).show()
                        reloadScansAsync(currentIndex)
                    }
                    is RotateOutcome.NeedsWritePermission -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            pendingRotateUri = outcome.uri
                            val pi = MediaStore.createWriteRequest(contentResolver, listOf(outcome.uri))
                            writePermissionLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                        } else {
                            Toast.makeText(this, R.string.image_rotate_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                    is RotateOutcome.Failed -> {
                        Toast.makeText(this, R.string.image_rotate_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun tagImage() {
        val current = currentItemOrNull() ?: return
        if (StorageHelper.isPngUri(this, current.uri)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.format_not_supported)
                .setMessage(R.string.format_not_supported_message)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }
        TagEditorFragment.newInstance(current.uri).show(supportFragmentManager, "tageditor_view")
    }

    private fun confirmDeleteCurrent() {
        if (currentItemOrNull() == null) return
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm_title)
            .setMessage(R.string.confirm_delete_text)
            .setPositiveButton(R.string.answer_yes) { dialog, _ ->
                dialog.dismiss()
                deleteCurrentAsync()
            }
            .setNegativeButton(R.string.answer_no, null)
            .show()
    }

    private fun deleteCurrentAsync() {
        val current = currentItemOrNull() ?: return
        val keepIndex = mViewPager.currentItem
        ioExecutor.execute {
            val outcome = StorageHelper.deleteImage(applicationContext, current.uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    is DeleteOutcome.Deleted -> reloadScansAsync(keepIndex)
                    is DeleteOutcome.NeedsPermission -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val pi = MediaStore.createDeleteRequest(contentResolver, listOf(outcome.uri))
                            deletePermissionLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                        } else {
                            Toast.makeText(this, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                    is DeleteOutcome.Failed -> {
                        Toast.makeText(this, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun shareImage() {
        val current = currentItemOrNull() ?: return
        val shareUri = StorageHelper.toShareableUri(this, current.uri)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = StorageHelper.getMimeType(this@FullScreenViewActivity, current.uri)
            putExtra(Intent.EXTRA_STREAM, shareUri)
            clipData = ClipData.newRawUri("scan", shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_snackbar)))
    }

    private fun showProgressDialog(message: String) {
        dismissProgressDialog()
        progressDialog = AlertDialog.Builder(this)
            .setMessage(message)
            .setCancelable(false)
            .create()
        progressDialog?.show()
    }

    private fun dismissProgressDialog() {
        progressDialog?.dismiss()
        progressDialog = null
    }

    companion object {
        const val EXTRA_FILTER_GROUP = "extra_filter_group"
    }
}

package com.todobom.opennotescanner

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.hardware.Camera
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import coil.load
import com.todobom.opennotescanner.helpers.AnimationRunnable
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine
import com.todobom.opennotescanner.helpers.OpenNoteMessage
import com.todobom.opennotescanner.helpers.PreviewFrame
import com.todobom.opennotescanner.helpers.ScanFilterMode
import com.todobom.opennotescanner.helpers.ScanTopicDialogFragment
import com.todobom.opennotescanner.helpers.ScannedDocument
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.helpers.Utils
import com.todobom.opennotescanner.updates.HaokeUpdateController
import com.todobom.opennotescanner.views.HUDCanvasView
import com.todobom.opennotescanner.views.PdfExportDialogFragment
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfInt
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("DEPRECATION")
class OpenNoteScannerActivity : BaseLocaleActivity(),
    SurfaceHolder.Callback,
    Camera.PictureCallback,
    Camera.PreviewCallback,
    ScanTopicDialogFragment.SetTopicDialogListener,
    SensorEventListener {

    var mDocumentAspectRatio: Double = 0.0
    var hUD: HUDCanvasView? = null
        private set

    private lateinit var scannerRoot: View
    private lateinit var viewfinderContainer: FrameLayout
    private lateinit var mSurfaceView: SurfaceView
    private lateinit var mWaitSpinner: View
    private lateinit var captureFlashOverlay: View
    private lateinit var shutterOuterRing: View
    private lateinit var scanDocButton: ImageButton
    private lateinit var topControlsContainer: View
    private lateinit var bottomDockContainer: View

    private lateinit var flashModeButton: ImageButton
    private lateinit var galleryButton: View
    private lateinit var galleryCountText: TextView
    private lateinit var settingsButton: ImageButton

    private lateinit var modeStatusBadge: View
    private lateinit var statusDotView: View
    private lateinit var modeStatusText: TextView
    private lateinit var modeSingleTab: TextView
    private lateinit var modeBatchTab: TextView
    private lateinit var footerStatusHint: TextView

    private lateinit var filterPills: Map<ScanFilterMode, TextView>

    private lateinit var cameraPermissionPanel: View
    private lateinit var permissionGrantButton: Button
    private lateinit var permissionSettingsButton: Button

    private lateinit var importGalleryButton: View
    private lateinit var idCardModeButton: View
    private lateinit var batchDockPill: View
    private lateinit var batchThumbView: ImageView
    private lateinit var batchCountText: TextView

    private lateinit var mSharedPref: SharedPreferences
    private lateinit var sensorManager: SensorManager

    private var mImageThread: HandlerThread? = null
    private var mImageProcessor: ImageProcessor? = null
    private var mSurfaceHolder: SurfaceHolder? = null
    private var mCamera: Camera? = null
    private var mediaActionSound: MediaActionSound? = null
    private val helperExecutor = Executors.newSingleThreadExecutor()

    private var cachedPreviewWidth = 0
    private var cachedPreviewHeight = 0

    @Volatile
    private var mFocused = false

    @Volatile
    private var safeToTakePicture = false

    @Volatile
    private var imageProcessorBusy = true

    @Volatile
    private var attemptToFocus = false

    @Volatile
    private var scanClicked = false

    @Volatile
    private var colorMode = true

    @Volatile
    private var filterMode = true

    @Volatile
    private var autoMode = false

    @Volatile
    private var batchMode = false

    @Volatile
    private var documentDetected = false

    @Volatile
    private var currentFilterMode: ScanFilterMode = ScanFilterMode.SHADOW_FREE

    private var mFlashMode = false
    private var mBugRotate = false
    private var openCvInitialized = false
    private var permissionsAskedOnce = false
    private var pendingPictureBytes: ByteArray? = null
    private var scanTopic: String? = null
    private val batchCapturedUris = ArrayList<Uri>()
    private val focusInProgress = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    lateinit var accelerometerReading: FloatArray
    lateinit var magnetometerReading: FloatArray

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val cameraGranted = results[Manifest.permission.CAMERA] == true || hasCameraPermission()
        if (cameraGranted) {
            cameraPermissionPanel.visibility = View.GONE
            startCameraSurfaceIfReady()
        } else {
            showPermissionOverlay()
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, R.string.storage_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    private val importImagesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val intent = Intent(this, ScanReviewActivity::class.java).apply {
            putExtra(ScanReviewActivity.EXTRA_MODE, ScanReviewActivity.MODE_IMPORT_MULTI)
            putParcelableArrayListExtra(ScanReviewActivity.EXTRA_INPUT_URIS, ArrayList(uris))
            putExtra(ScanReviewActivity.EXTRA_DEFAULT_FILTER, currentFilterMode.prefValue)
        }
        reviewActivityLauncher.launch(intent)
    }

    private val reviewActivityLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val saved = result.data?.let {
                IntentCompat.getParcelableArrayListExtra(it, ScanReviewActivity.EXTRA_SAVED_URIS, Uri::class.java)
            }
            if (!saved.isNullOrEmpty() && batchMode) {
                batchCapturedUris.addAll(saved)
                updateBatchDockUi()
            }
            refreshGalleryCountAsync()
        }
    }

    fun isColorMode(): Boolean = colorMode
    fun isFilterMode(): Boolean = filterMode
    fun getCurrentFilterMode(): ScanFilterMode = currentFilterMode

    fun setImageProcessorBusy(busy: Boolean) {
        this.imageProcessorBusy = busy
    }

    fun setAttemptToFocus(attempt: Boolean) {
        this.attemptToFocus = attempt
    }

    fun onDocumentDetectionStateChanged(detected: Boolean) {
        if (documentDetected == detected) return
        documentDetected = detected
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                updateStatusVisuals()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySwissSystemBars(forceDarkBars = false, navBarColorRes = R.color.swiss_bg)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        accelerometerReading = FloatArray(3)
        magnetometerReading = FloatArray(3)
        mSharedPref = PreferenceManager.getDefaultSharedPreferences(this)
        currentFilterMode = ScanFilterMode.fromPrefValue(
            mSharedPref.getString("default_filter_mode", ScanFilterMode.SHADOW_FREE.prefValue)
        )
        autoMode = mSharedPref.getBoolean("scanner_auto_mode", false)
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager

        setContentView(R.layout.activity_open_note_scanner)

        scannerRoot = findViewById(R.id.scannerRoot)
        viewfinderContainer = findViewById(R.id.viewfinderContainer)
        mSurfaceView = findViewById(R.id.surfaceView)
        hUD = findViewById(R.id.hud)
        mWaitSpinner = findViewById(R.id.wait_spinner)
        captureFlashOverlay = findViewById(R.id.captureFlashOverlay)
        shutterOuterRing = findViewById(R.id.shutterOuterRing)
        scanDocButton = findViewById(R.id.scanDocButton)
        topControlsContainer = findViewById(R.id.topControlsContainer)
        bottomDockContainer = findViewById(R.id.bottomDockContainer)

        flashModeButton = findViewById(R.id.flashModeButton)
        galleryButton = findViewById(R.id.galleryButton)
        galleryCountText = findViewById(R.id.galleryCountText)
        settingsButton = findViewById(R.id.settingsButton)

        modeStatusBadge = findViewById(R.id.modeStatusBadge)
        statusDotView = findViewById(R.id.statusDotView)
        modeStatusText = findViewById(R.id.modeStatusText)
        modeSingleTab = findViewById(R.id.modeSingleTab)
        modeBatchTab = findViewById(R.id.modeBatchTab)
        footerStatusHint = findViewById(R.id.footerStatusHint)

        filterPills = linkedMapOf(
            ScanFilterMode.SHADOW_FREE to findViewById(R.id.filterPillShadowFree),
            ScanFilterMode.GRAYSCALE to findViewById(R.id.filterPillGrayscale),
            ScanFilterMode.BW_DOCUMENT to findViewById(R.id.filterPillBw),
            ScanFilterMode.COLOR_VIVID to findViewById(R.id.filterPillVivid),
            ScanFilterMode.ORIGINAL to findViewById(R.id.filterPillOriginal)
        )

        cameraPermissionPanel = findViewById(R.id.cameraPermissionPanel)
        permissionGrantButton = findViewById(R.id.permissionGrantButton)
        permissionSettingsButton = findViewById(R.id.permissionSettingsButton)

        importGalleryButton = findViewById(R.id.importGalleryButton)
        idCardModeButton = findViewById(R.id.idCardModeButton)
        batchDockPill = findViewById(R.id.batchDockPill)
        batchThumbView = findViewById(R.id.batchThumbView)
        batchCountText = findViewById(R.id.batchCountText)

        applyWindowInsets()
        setupControls()
    }

    private fun applyWindowInsets() {
        val baseTopPad = (6 * resources.displayMetrics.density).toInt()
        val baseBottomPad = (10 * resources.displayMetrics.density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(scannerRoot) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topControlsContainer.setPadding(
                topControlsContainer.paddingLeft,
                sysBars.top + baseTopPad,
                topControlsContainer.paddingRight,
                topControlsContainer.paddingBottom
            )
            bottomDockContainer.setPadding(
                bottomDockContainer.paddingLeft,
                bottomDockContainer.paddingTop,
                bottomDockContainer.paddingRight,
                sysBars.bottom + baseBottomPad
            )
            insets
        }
    }

    private fun setupControls() {
        mSurfaceView.setOnClickListener { triggerTapAutoFocus() }

        // Tap status pill or footer hint to toggle Auto / Manual capture
        val toggleAuto = View.OnClickListener {
            autoMode = !autoMode
            mSharedPref.edit().putBoolean("scanner_auto_mode", autoMode).apply()
            updateStatusVisuals()
            Toast.makeText(
                applicationContext,
                if (autoMode) R.string.autoMode else R.string.manualMode,
                Toast.LENGTH_SHORT
            ).show()
        }
        modeStatusBadge.setOnClickListener(toggleAuto)
        footerStatusHint.setOnClickListener(toggleAuto)

        // Single / Batch Segmented Mode Switcher
        modeSingleTab.setOnClickListener {
            if (batchMode) {
                batchMode = false
                updateModeSegmentVisuals()
                updateBatchDockUi()
                Toast.makeText(applicationContext, R.string.batch_mode_off, Toast.LENGTH_SHORT).show()
            }
        }
        modeBatchTab.setOnClickListener {
            if (!batchMode) {
                batchMode = true
                updateModeSegmentVisuals()
                updateBatchDockUi()
                Toast.makeText(applicationContext, R.string.batch_mode_on, Toast.LENGTH_SHORT).show()
            }
        }

        // Direct 5-Mode Swiss Filter Pills
        for ((mode, pillView) in filterPills) {
            pillView.setOnClickListener {
                if (currentFilterMode != mode) {
                    currentFilterMode = mode
                    filterMode = mode != ScanFilterMode.ORIGINAL
                    colorMode = mode == ScanFilterMode.COLOR_VIVID || mode == ScanFilterMode.SHADOW_FREE
                    saveAndBroadcastFilterMode()
                }
            }
        }

        // Tactile Spring Shutter Button
        scanDocButton.setOnClickListener {
            animateShutterTap()
            val directManualReview = !autoMode && !batchMode &&
                mSharedPref.getBoolean("review_after_capture", true)
            if (directManualReview || scanClicked || documentDetected) {
                fireCaptureFlash()
                requestPicture()
                waitSpinnerVisible()
            } else {
                scanClicked = true
                Toast.makeText(applicationContext, R.string.scanningToast, Toast.LENGTH_SHORT).show()
                updateStatusVisuals()
            }
        }

        importGalleryButton.setOnClickListener {
            importImagesLauncher.launch(arrayOf("image/*"))
        }

        idCardModeButton.setOnClickListener {
            startActivity(Intent(this, IdCardActivity::class.java))
        }

        batchDockPill.setOnClickListener {
            showBatchSummaryDialog()
        }

        flashModeButton.setOnClickListener {
            val desired = !mFlashMode
            val applied = setFlash(desired)
            if (desired && !applied) {
                Toast.makeText(applicationContext, R.string.flash_unavailable, Toast.LENGTH_SHORT).show()
            } else {
                mFlashMode = applied
                updateTopBarVisuals()
                Toast.makeText(
                    applicationContext,
                    if (mFlashMode) R.string.flash_on else R.string.flash_off,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        galleryButton.setOnClickListener {
            startActivity(Intent(this, GalleryGridActivity::class.java))
        }

        permissionGrantButton.setOnClickListener {
            requestRequiredPermissions()
        }
        permissionSettingsButton.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
            startActivity(intent)
        }

        updateAllHomeVisuals()
        updateBatchDockUi()
    }

    private fun animateShutterTap() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) return
        shutterOuterRing.animate().cancel()
        shutterOuterRing.animate()
            .scaleX(0.90f)
            .scaleY(0.90f)
            .setDuration(100L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                shutterOuterRing.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(OvershootInterpolator(1.6f))
                    .start()
            }
            .start()
    }

    private fun fireCaptureFlash() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) return
        captureFlashOverlay.animate().cancel()
        captureFlashOverlay.alpha = 0.78f
        captureFlashOverlay.animate()
            .alpha(0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun saveAndBroadcastFilterMode() {
        mSharedPref.edit().putString("default_filter_mode", currentFilterMode.prefValue).apply()
        sendImageProcessorMessage("filterPreset", currentFilterMode)
        updateFilterPillVisuals()
    }

    private fun updateAllHomeVisuals() {
        updateTopBarVisuals()
        updateModeSegmentVisuals()
        updateFilterPillVisuals()
        updateStatusVisuals()
    }

    private fun updateTopBarVisuals() {
        flashModeButton.setBackgroundResource(
            if (mFlashMode) R.drawable.bg_swiss_top_btn_active else R.drawable.bg_swiss_top_btn
        )
        flashModeButton.imageTintList = ContextCompat.getColorStateList(
            this,
            if (mFlashMode) R.color.swiss_pine else R.color.text_primary
        )
    }

    private fun updateModeSegmentVisuals() {
        val activeColor = Color.WHITE
        val inactiveColor = ContextCompat.getColor(this, R.color.text_secondary)
        if (!batchMode) {
            modeSingleTab.setBackgroundResource(R.drawable.bg_swiss_segment_active)
            modeSingleTab.setTextColor(activeColor)
            modeBatchTab.background = null
            modeBatchTab.setTextColor(inactiveColor)
        } else {
            modeSingleTab.background = null
            modeSingleTab.setTextColor(inactiveColor)
            modeBatchTab.setBackgroundResource(R.drawable.bg_swiss_segment_active)
            modeBatchTab.setTextColor(activeColor)
        }
    }

    private fun updateFilterPillVisuals() {
        val selectedText = Color.WHITE
        val unselectedText = ContextCompat.getColor(this, R.color.text_secondary)
        for ((mode, pill) in filterPills) {
            val selected = mode == currentFilterMode
            pill.setBackgroundResource(
                if (selected) R.drawable.bg_swiss_filter_selected else R.drawable.bg_swiss_filter_unselected
            )
            pill.setTextColor(if (selected) selectedText else unselectedText)
            pill.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateStatusVisuals() {
        statusDotView.alpha = if (documentDetected || autoMode) 1.0f else 0.45f
        modeStatusText.text = when {
            documentDetected && autoMode -> getString(R.string.home_status_locked_auto)
            documentDetected -> getString(R.string.home_status_locked_manual)
            autoMode -> getString(R.string.home_status_searching_auto)
            else -> getString(R.string.home_status_searching_manual)
        }
        val folder = StorageHelper.normalizeFolderName(mSharedPref.getString("storage_folder", "OpenNoteScanner"))
        footerStatusHint.text = if (autoMode) {
            getString(R.string.home_footer_auto_on, folder)
        } else {
            getString(R.string.home_footer_auto_off, folder)
        }
    }

    private fun updateBatchDockUi() {
        if (batchCapturedUris.isNotEmpty()) {
            batchDockPill.visibility = View.VISIBLE
            batchCountText.text = getString(R.string.batch_count_done, batchCapturedUris.size)
            batchThumbView.load(batchCapturedUris.last()) {
                size(120, 120)
            }
        } else {
            batchDockPill.visibility = View.GONE
        }
    }

    private fun refreshGalleryCountAsync() {
        helperExecutor.execute {
            val count = runCatching { StorageHelper.queryScannedImages(applicationContext, null).size }
                .getOrDefault(0)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    galleryCountText.text = count.toString()
                }
            }
        }
    }

    private fun showBatchSummaryDialog() {
        if (batchCapturedUris.isEmpty()) return
        val actions = arrayOf(
            getString(R.string.batch_action_export_pdf),
            getString(R.string.batch_action_move_group),
            getString(R.string.batch_action_open_gallery),
            getString(R.string.batch_action_clear)
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.batch_summary_title, batchCapturedUris.size))
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        val copy = ArrayList(batchCapturedUris)
                        PdfExportDialogFragment.newInstance(copy, null)
                            .show(supportFragmentManager, "pdf_export_dialog")
                    }
                    1 -> promptMoveBatchToGroup()
                    2 -> {
                        batchCapturedUris.clear()
                        updateBatchDockUi()
                        startActivity(Intent(this, GalleryGridActivity::class.java))
                    }
                    3 -> {
                        batchCapturedUris.clear()
                        updateBatchDockUi()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptMoveBatchToGroup() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0) }
        val input = EditText(this).apply {
            hint = getString(R.string.folder_name_hint)
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_swiss_input)
            setPadding(pad * 3 / 4, pad / 2, pad * 3 / 4, pad / 2)
        }
        container.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_create_or_move_title)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                val groupName = StorageHelper.sanitizeGroupName(input.text?.toString())
                if (groupName == null) {
                    Toast.makeText(this, R.string.folder_name_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val targets = ArrayList(batchCapturedUris)
                helperExecutor.execute {
                    val moved = StorageHelper.moveImagesToGroup(applicationContext, targets, groupName)
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            getString(R.string.folder_moved_count, moved, groupName),
                            Toast.LENGTH_SHORT
                        ).show()
                        batchCapturedUris.clear()
                        updateBatchDockUi()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestRequiredPermissions() {
        val needed = ArrayList<String>()
        if (!hasCameraPermission()) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun showPermissionOverlay() {
        cameraPermissionPanel.visibility = View.VISIBLE
        mSurfaceView.visibility = View.GONE
    }

    private fun startCameraSurfaceIfReady() {
        if (!openCvInitialized || !hasCameraPermission()) return
        cameraPermissionPanel.visibility = View.GONE
        if (mSurfaceHolder == null) {
            mSurfaceHolder = mSurfaceView.holder.also { holder ->
                holder.addCallback(this)
            }
        }
        mSurfaceView.visibility = View.VISIBLE
        if (mCamera == null && mSurfaceHolder?.surface?.isValid == true) {
            openAndConfigureCamera(mSurfaceHolder!!)
            refreshCamera()
        }
    }

    override fun onResume() {
        super.onResume()
        applySwissSystemBars(forceDarkBars = false, navBarColorRes = R.color.swiss_bg)
        currentFilterMode = ScanFilterMode.fromPrefValue(
            mSharedPref.getString("default_filter_mode", currentFilterMode.prefValue)
        )
        filterMode = currentFilterMode != ScanFilterMode.ORIGINAL
        colorMode = currentFilterMode == ScanFilterMode.COLOR_VIVID || currentFilterMode == ScanFilterMode.SHADOW_FREE
        updateAllHomeVisuals()
        refreshGalleryCountAsync()

        if (!openCvInitialized) {
            openCvInitialized = DocumentEnhanceEngine.ensureOpenCvLoaded()
            if (!openCvInitialized) {
                Log.e(TAG, "Bundled OpenCV initialization failed")
                Toast.makeText(this, R.string.opencv_init_failed, Toast.LENGTH_LONG).show()
                return
            }
        }

        startWorkerThread()
        registerSensors()

        if (hasCameraPermission()) {
            startCameraSurfaceIfReady()
        } else {
            showPermissionOverlay()
            if (!permissionsAskedOnce) {
                permissionsAskedOnce = true
                requestRequiredPermissions()
            }
        }

        // Quiet foreground check for Haoke signed updates on settled home screen
        HaokeUpdateController.onForegroundHomeResumed(this) {
            !isFinishing && !isDestroyed && cameraPermissionPanel.visibility != View.VISIBLE
        }
    }

    override fun onPause() {
        super.onPause()
        HaokeUpdateController.onForegroundHomePaused()
        sensorManager.unregisterListener(this)
        releaseCamera()
        stopWorkerThread()
    }

    override fun onDestroy() {
        super.onDestroy()
        helperExecutor.shutdown()
        mediaActionSound?.release()
        mediaActionSound = null
    }

    private fun startWorkerThread() {
        stopWorkerThread()
        val thread = HandlerThread("OpenNoteScanner-Worker").apply { start() }
        mImageThread = thread
        mImageProcessor = ImageProcessor(thread.looper, this).also { proc ->
            proc.setBugRotate(mSharedPref.getBoolean("bug_rotate", false))
        }
        setImageProcessorBusy(false)
    }

    private fun stopWorkerThread() {
        setImageProcessorBusy(true)
        mImageProcessor?.removeCallbacksAndMessages(null)
        mImageProcessor = null
        mImageThread?.quitSafely()
        mImageThread = null
    }

    private fun registerSensors() {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also { acc ->
            sensorManager.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL, SensorManager.SENSOR_DELAY_UI)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.also { mag ->
            sensorManager.registerListener(this, mag, SensorManager.SENSOR_DELAY_NORMAL, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun releaseCamera() {
        val camera = mCamera ?: return
        mCamera = null
        safeToTakePicture = false
        try {
            camera.setPreviewCallback(null)
            camera.stopPreview()
        } catch (_: Exception) {
        }
        try {
            camera.release()
        } catch (_: Exception) {
        }
    }

    fun setFlash(stateFlash: Boolean): Boolean {
        val camera = mCamera ?: return false
        return try {
            val params = camera.parameters
            val supported = params.supportedFlashModes ?: return false
            val targetMode = if (stateFlash) Camera.Parameters.FLASH_MODE_TORCH else Camera.Parameters.FLASH_MODE_OFF
            if (!supported.contains(targetMode)) return false
            params.flashMode = targetMode
            camera.parameters = params
            stateFlash
        } catch (e: Exception) {
            Log.w(TAG, "Failed setting flash mode", e)
            false
        }
    }

    private fun triggerTapAutoFocus() {
        val camera = mCamera ?: return
        if (!safeToTakePicture || !focusInProgress.compareAndSet(false, true)) return
        try {
            val modes = camera.parameters.supportedFocusModes
            if (modes != null && (modes.contains(Camera.Parameters.FOCUS_MODE_AUTO) ||
                    modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
            ) {
                camera.cancelAutoFocus()
                camera.autoFocus { success, _ ->
                    mFocused = success || true
                    focusInProgress.set(false)
                    mainHandler.postDelayed({ setFocusParameters() }, 1500L)
                }
            } else {
                focusInProgress.set(false)
            }
        } catch (_: Exception) {
            focusInProgress.set(false)
        }
    }

    fun waitSpinnerVisible() {
        runOnUiThread { mWaitSpinner.visibility = View.VISIBLE }
    }

    fun waitSpinnerInvisible() {
        runOnUiThread { mWaitSpinner.visibility = View.GONE }
    }

    fun notifyImageSaveFailed() {
        runOnUiThread {
            Toast.makeText(applicationContext, R.string.image_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun selectOptimalPreviewSize(supported: List<Camera.Size>, targetRatio: Float): Camera.Size? {
        if (supported.isEmpty()) return null
        val reasonable = supported.filter { max(it.width, it.height) <= 1920 }
        val pool = if (reasonable.isNotEmpty()) reasonable else supported

        return pool.minWithOrNull(
            compareBy<Camera.Size> {
                val ratio = it.width.toFloat() / it.height.toFloat()
                abs(ratio - targetRatio)
            }.thenByDescending { it.width * it.height }
        )
    }

    private fun getMaxPictureResolution(supported: List<Camera.Size>, previewRatio: Float): Camera.Size? {
        var maxPixels = 0L
        var ratioMaxPixels = 0L
        var currentMaxRes: Camera.Size? = null
        var ratioCurrentMaxRes: Camera.Size? = null

        for (r in supported) {
            val pictureRatio = r.width.toFloat() / r.height.toFloat()
            val pixels = r.width.toLong() * r.height.toLong()
            if (abs(pictureRatio - previewRatio) < 0.05f && pixels > ratioMaxPixels) {
                ratioMaxPixels = pixels
                ratioCurrentMaxRes = r
            }
            if (pixels > maxPixels) {
                maxPixels = pixels
                currentMaxRes = r
            }
        }
        val matchAspect = mSharedPref.getBoolean("match_aspect", true)
        return if (ratioCurrentMaxRes != null && matchAspect) ratioCurrentMaxRes else currentMaxRes
    }

    private fun findBestCamera(): Int {
        var cameraId = -1
        val count = Camera.getNumberOfCameras()
        for (i in 0 until count) {
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(i, info)
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                return i
            }
            cameraId = i
        }
        return cameraId
    }

    fun setFocusParameters() {
        val camera = mCamera ?: return
        try {
            val param = camera.parameters
            val supportedModes = param.supportedFocusModes
            if (supportedModes != null && supportedModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                param.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            } else if (supportedModes != null && supportedModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                param.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            } else {
                mFocused = true
                return
            }

            if (param.maxNumFocusAreas > 0) {
                val targetFocusRect = Rect(-500, -500, 500, 500)
                val focusList = arrayListOf(Camera.Area(targetFocusRect, 1000))
                param.focusAreas = focusList
                if (param.maxNumMeteringAreas > 0) {
                    param.meteringAreas = focusList
                }
            }

            try {
                camera.setAutoFocusMoveCallback { start, _ ->
                    mFocused = !start
                }
            } catch (_: Exception) {
            }
            camera.parameters = param
        } catch (e: Exception) {
            Log.d(TAG, "Unable to apply focus parameters: ${e.message}")
            mFocused = true
        }
    }

    private fun openAndConfigureCamera(holder: SurfaceHolder) {
        if (mCamera != null) return
        val cameraId = findBestCamera()
        if (cameraId < 0) {
            Toast.makeText(this, R.string.camera_open_failed, Toast.LENGTH_LONG).show()
            return
        }
        val camera = try {
            Camera.open(cameraId)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Camera.open failed", e)
            Toast.makeText(this, R.string.camera_open_failed, Toast.LENGTH_LONG).show()
            return
        }
        mCamera = camera

        val vfW = viewfinderContainer.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val vfH = viewfinderContainer.height.takeIf { it > 0 } ?: (resources.displayMetrics.heightPixels * 0.62f).toInt()
        val containerRatio = vfH.toFloat() / max(1, vfW).toFloat()

        val param = camera.parameters
        param.pictureFormat = ImageFormat.JPEG

        val pSize = selectOptimalPreviewSize(param.supportedPreviewSizes ?: emptyList(), containerRatio)
        if (pSize == null) {
            releaseCamera()
            Toast.makeText(this, R.string.camera_open_failed, Toast.LENGTH_LONG).show()
            return
        }
        param.setPreviewSize(pSize.width, pSize.height)
        cachedPreviewWidth = pSize.width
        cachedPreviewHeight = pSize.height

        // Center-crop SurfaceView + HUD to preserve exact camera aspect ratio inside the rounded Swiss viewfinder
        val previewRatio = pSize.width.toFloat() / pSize.height.toFloat() // height/width in portrait
        val targetW: Int
        val targetH: Int
        if (containerRatio > previewRatio) {
            targetH = vfH
            targetW = (vfH / previewRatio).toInt().coerceAtLeast(vfW)
        } else {
            targetW = vfW
            targetH = (vfW * previewRatio).toInt().coerceAtLeast(vfH)
        }
        val surfaceLp = FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
        mSurfaceView.layoutParams = surfaceLp
        hUD?.layoutParams = FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)

        val docPageFormat = mSharedPref.getString("document_page_format", "0")
        mDocumentAspectRatio = if (docPageFormat == "0.0001") {
            val w = Utils.parsePositiveFloat(mSharedPref.getString("custom_pageformat_width", "0"))
            val h = Utils.parsePositiveFloat(mSharedPref.getString("custom_pageformat_height", "0"))
            if (w > 0f && h > 0f) (h / w).toDouble() else 0.0
        } else {
            Utils.parsePositiveFloat(docPageFormat).toDouble()
        }

        val maxRes = getMaxPictureResolution(param.supportedPictureSizes ?: emptyList(), previewRatio)
        if (maxRes != null) {
            param.setPictureSize(maxRes.width, maxRes.height)
        }

        val supportedFlash = param.supportedFlashModes
        if (supportedFlash != null) {
            val mode = if (mFlashMode) Camera.Parameters.FLASH_MODE_TORCH else Camera.Parameters.FLASH_MODE_OFF
            if (supportedFlash.contains(mode)) {
                param.flashMode = mode
            }
        }

        try {
            camera.parameters = param
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to set camera parameters", e)
        }

        mBugRotate = mSharedPref.getBoolean("bug_rotate", false)
        camera.setDisplayOrientation(if (mBugRotate) 270 else 90)
        mImageProcessor?.reloadPreferences()
        mImageProcessor?.setBugRotate(mBugRotate)

        setFocusParameters()
        mFocused = true
        safeToTakePicture = true

        if (mediaActionSound == null) {
            mediaActionSound = MediaActionSound().apply {
                load(MediaActionSound.SHUTTER_CLICK)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        mSurfaceHolder = holder
        openAndConfigureCamera(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        mSurfaceHolder = holder
        if (mCamera == null) {
            openAndConfigureCamera(holder)
        }
        refreshCamera()
    }

    private fun refreshCamera() {
        val camera = mCamera ?: return
        val holder = mSurfaceHolder ?: return
        try {
            camera.stopPreview()
        } catch (_: Exception) {
        }
        try {
            camera.setPreviewDisplay(holder)
            camera.startPreview()
            camera.setPreviewCallback(this)
        } catch (e: Exception) {
            Log.w(TAG, "refreshCamera failed: ${e.message}")
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        releaseCamera()
    }

    override fun onPreviewFrame(data: ByteArray, camera: Camera) {
        if (!openCvInitialized || !mFocused || imageProcessorBusy) return
        val w = cachedPreviewWidth
        val h = cachedPreviewHeight
        if (w <= 0 || h <= 0) return

        val expectedYuvBytes = w * h * 3 / 2
        if (data.size < expectedYuvBytes) return

        setImageProcessorBusy(true)
        var yuv: Mat? = null
        try {
            yuv = Mat(Size(w.toDouble(), h * 1.5), CvType.CV_8UC1)
            yuv.put(0, 0, data)
            val rgba = Mat(Size(w.toDouble(), h.toDouble()), CvType.CV_8UC4)
            Imgproc.cvtColor(yuv, rgba, Imgproc.COLOR_YUV2RGBA_NV21, 4)
            sendImageProcessorMessage("previewFrame", PreviewFrame(rgba, autoMode, !(autoMode || scanClicked)))
        } catch (e: Throwable) {
            Log.e(TAG, "onPreviewFrame error", e)
            setImageProcessorBusy(false)
        } finally {
            yuv?.release()
        }
    }

    fun invalidateHUD() {
        runOnUiThread { hUD?.invalidate() }
    }

    fun requestPicture(): Boolean {
        val camera = mCamera ?: return false
        if (safeToTakePicture) {
            safeToTakePicture = false
            return try {
                camera.takePicture(null, null, this)
                true
            } catch (e: RuntimeException) {
                Log.e(TAG, "takePicture failed", e)
                safeToTakePicture = true
                waitSpinnerInvisible()
                false
            }
        }
        return false
    }

    override fun onPictureTaken(data: ByteArray, camera: Camera) {
        shootSound()
        setFocusParameters()
        pendingPictureBytes = data

        if (mSharedPref.getBoolean("custom_scan_topic", false)) {
            if (!isFinishing && !isDestroyed) {
                ScanTopicDialogFragment().show(supportFragmentManager, "scan_topic_dialog")
                return
            }
        }
        scanTopic = null
        issueProcessingOfTakenPicture()
    }

    override fun onFinishTopicDialog(inputText: String?) {
        scanTopic = inputText
        issueProcessingOfTakenPicture()
    }

    private fun issueProcessingOfTakenPicture() {
        val bytes = pendingPictureBytes
        pendingPictureBytes = null
        scanClicked = false
        safeToTakePicture = true
        if (bytes == null) {
            waitSpinnerInvisible()
            refreshCamera()
            return
        }

        val isIntentCapture = intent?.action == MediaStore.ACTION_IMAGE_CAPTURE
        val reviewEnabled = mSharedPref.getBoolean("review_after_capture", true)

        if (reviewEnabled && !batchMode && !autoMode && !isIntentCapture) {
            waitSpinnerVisible()
            helperExecutor.execute {
                val tempFile = prepareUprightTempCapture(bytes)
                runOnUiThread {
                    waitSpinnerInvisible()
                    if (tempFile == null || isFinishing || isDestroyed) {
                        notifyImageSaveFailed()
                        refreshCamera()
                    } else {
                        val reviewIntent = Intent(this, ScanReviewActivity::class.java).apply {
                            putExtra(ScanReviewActivity.EXTRA_MODE, ScanReviewActivity.MODE_CAPTURE_SINGLE)
                            putExtra(ScanReviewActivity.EXTRA_TEMP_FILE_PATH, tempFile.absolutePath)
                            putExtra(ScanReviewActivity.EXTRA_SCAN_TOPIC, scanTopic)
                            putExtra(ScanReviewActivity.EXTRA_DEFAULT_FILTER, currentFilterMode.prefValue)
                        }
                        reviewActivityLauncher.launch(reviewIntent)
                    }
                }
            }
            return
        }

        setImageProcessorBusy(true)
        sendImageProcessorMessage("pictureTaken", bytes)
    }

    private fun prepareUprightTempCapture(jpegBytes: ByteArray): File? {
        var encoded: MatOfByte? = null
        var img: Mat? = null
        var transposed: Mat? = null
        var upright: Mat? = null
        return try {
            encoded = MatOfByte(*jpegBytes)
            img = Imgcodecs.imdecode(encoded, Imgcodecs.IMREAD_COLOR)
            if (img == null || img.empty()) return null
            if (mBugRotate) {
                Core.flip(img, img, -1)
            }
            transposed = img.t()
            upright = Mat()
            Core.flip(transposed, upright, 1)
            val uprightBytes = DocumentEnhanceEngine.encodeBgrMat(upright, isPng = false, jpegQuality = 94)
                ?: return null
            val tmp = File.createTempFile("ons_raw_", ".jpg", cacheDir)
            FileOutputStream(tmp).use { it.write(uprightBytes) }
            tmp
        } catch (e: Exception) {
            Log.e(TAG, "prepareUprightTempCapture failed", e)
            null
        } finally {
            upright?.release()
            transposed?.release()
            img?.release()
            encoded?.release()
        }
    }

    fun sendImageProcessorMessage(messageText: String, obj: Any?) {
        val processor = mImageProcessor ?: return
        val msg = processor.obtainMessage()
        msg.obj = OpenNoteMessage(messageText, obj)
        processor.sendMessage(msg)
    }

    fun saveDocument(scannedDocument: ScannedDocument) {
        val doc = scannedDocument.processed ?: scannedDocument.original
        val isPng = mSharedPref.getBoolean("save_png", false)
        val suffix = if (isPng) ".png" else ".jpg"
        val isIntentCapture = intent?.action == MediaStore.ACTION_IMAGE_CAPTURE

        val rotated = Mat()
        val encoded = MatOfByte()
        val encodeParams = if (isPng) {
            MatOfInt(Imgcodecs.IMWRITE_PNG_COMPRESSION, 3)
        } else {
            MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 92)
        }

        val imageBytes: ByteArray = try {
            val transposed = doc.t()
            try {
                Core.flip(transposed, rotated, 1)
            } finally {
                transposed.release()
            }
            val ok = Imgcodecs.imencode(suffix, rotated, encoded, encodeParams)
            if (!ok) {
                notifyImageSaveFailed()
                runOnUiThread { refreshCamera() }
                return
            }
            encoded.toArray()
        } finally {
            rotated.release()
            encoded.release()
            encodeParams.release()
        }

        if (isIntentCapture) {
            val outputUri = IntentCompat.getParcelableExtra(intent, MediaStore.EXTRA_OUTPUT, Uri::class.java)
            if (outputUri != null) {
                val ok = StorageHelper.writeBytesToOutputUri(this, outputUri, imageBytes, isPng)
                runOnUiThread {
                    if (ok) {
                        setResult(RESULT_OK, intent)
                    } else {
                        setResult(RESULT_CANCELED)
                        Toast.makeText(applicationContext, R.string.image_save_failed, Toast.LENGTH_LONG).show()
                    }
                    finish()
                }
            } else {
                val thumb = decodeSmallThumbnail(imageBytes, 512)
                runOnUiThread {
                    if (thumb != null) {
                        setResult(RESULT_OK, Intent().putExtra("data", thumb))
                    } else {
                        setResult(RESULT_CANCELED)
                    }
                    finish()
                }
            }
            return
        }

        val savedUri = StorageHelper.saveScannedImage(this, imageBytes, isPng, scanTopic)
        if (savedUri == null) {
            notifyImageSaveFailed()
            runOnUiThread { refreshCamera() }
            return
        }

        val thumbBitmap = Utils.decodeSampledBitmapFromUri(this, savedUri, 480, 640)
        runOnUiThread {
            if (batchMode) {
                batchCapturedUris.add(savedUri)
                updateBatchDockUi()
            }
            refreshGalleryCountAsync()
            AnimationRunnable(this, savedUri, scannedDocument, thumbBitmap).run()
            refreshCamera()
        }
    }

    private fun decodeSmallThumbnail(bytes: ByteArray, maxEdge: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            opts.inSampleSize = Utils.calculateInSampleSize(opts, maxEdge, maxEdge)
            opts.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun shootSound() {
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            if (am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) != 0) {
                mediaActionSound?.play(MediaActionSound.SHUTTER_CLICK)
            }
        } catch (_: Exception) {
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, accelerometerReading, 0, min(event.values.size, accelerometerReading.size))
        } else if (event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, magnetometerReading, 0, min(event.values.size, magnetometerReading.size))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    companion object {
        private const val TAG = "OpenNoteScannerActivity"
    }
}

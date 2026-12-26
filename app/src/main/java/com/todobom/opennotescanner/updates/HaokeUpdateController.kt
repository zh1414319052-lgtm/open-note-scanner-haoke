package com.todobom.opennotescanner.updates

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.Lifecycle
import com.todobom.opennotescanner.R
import com.todobom.opennotescanner.helpers.AppLocaleHelper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/**
 * Android View/Activity controller for Haoke Signed Client Updates (v1) on Open Note Scanner.
 *
 * - Software ID: 7f200f67614f861a
 * - Stable Application ID: com.todobom.opennotescanner
 * - Pinned Ed25519 notification key: haoke-updates-000ef7a45a5a58d5
 * - Pinned shared Haoke Android release certificate SHA-256: 2634cbd6...
 * - Quiet settled-home foreground checks with 1-minute debounce and max 2 retries (1m -> 5m).
 * - Manual check exposed in Settings & About ("检查浩科版更新" / "Check for Haoke updates").
 * - Opens only cryptographically verified https://haoke.org/software/{id}/releases/{rel} in browser;
 *   zero APK auto-download, zero background polling, zero telemetry.
 */
object HaokeUpdateController {

    const val SOFTWARE_ID = "7f200f67614f861a"
    const val STABLE_APPLICATION_ID = "com.todobom.opennotescanner"
    const val QA_APPLICATION_ID = "com.todobom.opennotescanner.qa"
    const val STABLE_CERTIFICATE_SHA256 =
        "2634cbd6f8e2b791b666fef1cde457f95662387ea292320c69f9a56dfc33dc01"
    const val PINNED_KEY_ID = "haoke-updates-000ef7a45a5a58d5"
    const val PINNED_PUBLIC_KEY_BASE64 = "+8cSV1C+t+6GipgPi3a2zjZ4T3W/Z+tZDKzzO4tQXOY="

    private const val PREFS_NAME = "haoke_client_updates_v1"
    private const val SETTLE_DELAY_MS = 800L
    private const val RETRY_DELAY_FIRST_MS = 60_000L
    private const val RETRY_DELAY_SECOND_MS = 5L * 60_000L
    private const val MAX_SESSION_RETRIES = 2
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 12_000

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HaokeUpdate-IO").apply { isDaemon = true }
    }

    @Volatile
    private var cachedService: HaokeUpdateService? = null

    private var foregroundGeneration: Long = 0L
    private var retryCountThisVisit: Int = 0
    private var pendingTimerRunnable: Runnable? = null
    private var activeDialog: Dialog? = null

    fun onForegroundHomeResumed(activity: ComponentActivity, isHomeSettled: () -> Boolean) {
        cancelForegroundTimersOnly()
        foregroundGeneration++
        retryCountThisVisit = 0
        val gen = foregroundGeneration
        scheduleAutomaticCheck(activity, gen, SETTLE_DELAY_MS, isHomeSettled)
    }

    fun onForegroundHomePaused() {
        foregroundGeneration++
        cancelForegroundTimersOnly()
        cachedService?.cancelAutomatic()
    }

    fun checkManually(activity: ComponentActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val service = getOrCreateService(activity.applicationContext)
        if (service == null) {
            Toast.makeText(activity, R.string.haoke_update_unsupported, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(activity, R.string.haoke_update_checking, Toast.LENGTH_SHORT).show()
        ioExecutor.execute {
            val result = service.check(manual = true)
            mainHandler.post {
                if (!isActivityUsable(activity)) return@post
                when (result.status) {
                    HaokeUpdateCheckStatus.AVAILABLE -> {
                        val shown = service.present(
                            result = result,
                            automatic = false,
                            canPresent = { isActivityUsable(activity) && activeDialog?.isShowing != true },
                            show = { showUpdateDialog(activity, service, result.release!!) }
                        )
                        if (!shown && isActivityUsable(activity) && activeDialog?.isShowing != true) {
                            Toast.makeText(activity, R.string.haoke_update_unavailable, Toast.LENGTH_LONG).show()
                        }
                    }
                    HaokeUpdateCheckStatus.CURRENT ->
                        Toast.makeText(activity, R.string.haoke_update_current, Toast.LENGTH_SHORT).show()
                    HaokeUpdateCheckStatus.INCOMPATIBLE ->
                        Toast.makeText(activity, R.string.haoke_update_incompatible, Toast.LENGTH_LONG).show()
                    HaokeUpdateCheckStatus.INVALID ->
                        Toast.makeText(activity, R.string.haoke_update_invalid, Toast.LENGTH_LONG).show()
                    HaokeUpdateCheckStatus.UNSUPPORTED ->
                        Toast.makeText(activity, R.string.haoke_update_unsupported, Toast.LENGTH_LONG).show()
                    HaokeUpdateCheckStatus.UNAVAILABLE,
                    HaokeUpdateCheckStatus.CANCELLED,
                    HaokeUpdateCheckStatus.SKIPPED ->
                        Toast.makeText(activity, R.string.haoke_update_unavailable, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showUpdateDialog(
        activity: ComponentActivity,
        service: HaokeUpdateService,
        release: HaokeUpdateRelease
    ) {
        activeDialog?.dismiss()
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_haoke_update, null)
        view.findViewById<TextView>(R.id.updateDialogSubtitle).text =
            activity.getString(R.string.haoke_update_dialog_subtitle, release.versionName)
        view.findViewById<TextView>(R.id.updateDialogNotes).text =
            release.localizedNotes(AppLocaleHelper.isSimplifiedChinese())

        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(view)
            setCancelable(true)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val widthPx = (activity.resources.displayMetrics.widthPixels * 0.88).toInt()
                setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            setOnDismissListener {
                if (activeDialog === this) activeDialog = null
            }
        }

        view.findViewById<Button>(R.id.updateIgnoreBtn).setOnClickListener {
            dialog.dismiss()
            ioExecutor.execute { service.ignore(release) }
        }
        view.findViewById<Button>(R.id.updateLaterBtn).setOnClickListener {
            dialog.dismiss()
            ioExecutor.execute { service.snooze(release) }
        }
        view.findViewById<Button>(R.id.updateOpenPageBtn).setOnClickListener {
            dialog.dismiss()
            openExternalUrl(activity, release.pageUrl)
        }

        activeDialog = dialog
        dialog.show()
    }

    private fun openExternalUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_browser_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun scheduleAutomaticCheck(
        activity: ComponentActivity,
        generation: Long,
        delayMs: Long,
        isHomeSettled: () -> Boolean
    ) {
        cancelForegroundTimersOnly()
        val runnable = Runnable {
            pendingTimerRunnable = null
            if (generation != foregroundGeneration || !isActivityUsable(activity) || !isHomeSettled()) return@Runnable
            if (activeDialog?.isShowing == true) return@Runnable
            val service = getOrCreateService(activity.applicationContext) ?: return@Runnable
            ioExecutor.execute {
                val result = service.check(manual = false)
                mainHandler.post {
                    if (generation != foregroundGeneration || !isActivityUsable(activity) || !isHomeSettled()) return@post
                    when (result.status) {
                        HaokeUpdateCheckStatus.AVAILABLE -> {
                            service.present(
                                result = result,
                                automatic = true,
                                canPresent = {
                                    generation == foregroundGeneration &&
                                        isActivityUsable(activity) &&
                                        isHomeSettled() &&
                                        activeDialog?.isShowing != true
                                },
                                show = { showUpdateDialog(activity, service, result.release!!) }
                            )
                        }
                        HaokeUpdateCheckStatus.UNAVAILABLE,
                        HaokeUpdateCheckStatus.INVALID -> {
                            maybeScheduleRetry(activity, generation, null, isHomeSettled)
                        }
                        HaokeUpdateCheckStatus.SKIPPED -> {
                            val retryAfter = result.retryAfterMs
                            if (retryAfter != null && retryAfter > 0L) {
                                maybeScheduleRetry(activity, generation, retryAfter, isHomeSettled)
                            }
                        }
                        HaokeUpdateCheckStatus.CURRENT,
                        HaokeUpdateCheckStatus.INCOMPATIBLE,
                        HaokeUpdateCheckStatus.CANCELLED,
                        HaokeUpdateCheckStatus.UNSUPPORTED -> Unit
                    }
                }
            }
        }
        pendingTimerRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(0L))
    }

    private fun maybeScheduleRetry(
        activity: ComponentActivity,
        generation: Long,
        minDelayMs: Long?,
        isHomeSettled: () -> Boolean
    ) {
        if (generation != foregroundGeneration || !isActivityUsable(activity) || !isHomeSettled()) return
        if (retryCountThisVisit >= MAX_SESSION_RETRIES) return
        val baseDelay = if (retryCountThisVisit == 0) RETRY_DELAY_FIRST_MS else RETRY_DELAY_SECOND_MS
        val delayMs = if (minDelayMs != null) maxOf(minDelayMs, 1000L) else baseDelay
        retryCountThisVisit++
        scheduleAutomaticCheck(activity, generation, delayMs, isHomeSettled)
    }

    private fun cancelForegroundTimersOnly() {
        pendingTimerRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingTimerRunnable = null
    }

    private fun isActivityUsable(activity: ComponentActivity): Boolean =
        !activity.isFinishing &&
            !activity.isDestroyed &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun getOrCreateService(appContext: Context): HaokeUpdateService? {
        cachedService?.let { return it }
        val created = buildService(appContext) ?: return null
        cachedService = created
        return created
    }

    private fun buildService(appContext: Context): HaokeUpdateService? {
        return runCatching {
            val identity = readInstalledIdentity(appContext) ?: return null
            val publicKeyBytes = StrictBase64.decode(PINNED_PUBLIC_KEY_BASE64)
            val verifier = HaokeUpdateManifestVerifier(
                trustedKeys = mapOf(PINNED_KEY_ID to publicKeyBytes),
                allowedIdentities = setOf(
                    STABLE_APPLICATION_ID to "stable",
                    QA_APPLICATION_ID to "qa"
                ),
                expectedSoftwareId = SOFTWARE_ID
            )
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val store = object : HaokeUpdateStore {
                override fun read(key: String): String? = prefs.getString(key, null)
                override fun write(key: String, value: String): Boolean =
                    prefs.edit().putString(key, value).commit()
            }
            HaokeUpdateService(
                identity = identity,
                verifier = verifier,
                store = store,
                fetch = { token -> fetchEnvelopeBytes(identity, token) }
            )
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun readInstalledIdentity(context: Context): HaokeUpdateIdentity? {
        val pkgName = context.packageName
        val channel = when (pkgName) {
            STABLE_APPLICATION_ID -> "stable"
            QA_APPLICATION_ID -> "qa"
            else -> return null
        }
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
        }
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
        if (versionCode <= 0L) return null

        val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return null
            val signer = signingInfo.apkContentsSigners?.firstOrNull()
                ?: signingInfo.signingCertificateHistory?.lastOrNull()
                ?: return null
            signer.toByteArray()
        } else {
            pkgInfo.signatures?.firstOrNull()?.toByteArray() ?: return null
        }
        val certSha256 = MessageDigest.getInstance("SHA-256")
            .digest(certBytes)
            .joinToString("") { "%02x".format(it) }

        if (channel == "stable" && certSha256 != STABLE_CERTIFICATE_SHA256) {
            return null
        }

        return HaokeUpdateIdentity(
            applicationId = pkgName,
            channel = channel,
            versionCode = versionCode,
            certificateSha256 = certSha256,
            sdk = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        )
    }

    private fun fetchEnvelopeBytes(
        identity: HaokeUpdateIdentity,
        token: HaokeUpdateCancellation
    ): ByteArray {
        if (token.isCancelled) throw IOException("Cancelled")
        val endpoint = "https://haoke.org/api/client-updates/v1/${identity.applicationId}/${identity.channel}"
        val connection = (URL(endpoint).openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
        }
        token.onCancel = { runCatching { connection.disconnect() } }
        return try {
            if (token.isCancelled) throw IOException("Cancelled")
            val code = connection.responseCode
            val contentType = connection.contentType?.lowercase()?.substringBefore(';')?.trim()
            val contentLength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connection.contentLengthLong
            } else {
                connection.contentLength.toLong()
            }
            if (code != 200 ||
                contentType != "application/json" ||
                contentLength > HaokeUpdateManifestVerifier.MAX_ENVELOPE_BYTES
            ) {
                throw IOException("Update service unavailable")
            }
            val buffer = ByteArray(4096)
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                while (true) {
                    if (token.isCancelled) throw IOException("Cancelled")
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (out.size() + read > HaokeUpdateManifestVerifier.MAX_ENVELOPE_BYTES) {
                        throw IOException("Envelope size exceeded")
                    }
                    out.write(buffer, 0, read)
                }
            }
            out.toByteArray()
        } finally {
            token.onCancel = null
            runCatching { connection.disconnect() }
        }
    }
}

package com.todobom.opennotescanner

import android.content.Context
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import com.todobom.opennotescanner.helpers.AppLocaleHelper
import org.matomo.sdk.TrackerBuilder
import org.matomo.sdk.extra.DownloadTracker.Extra.ApkChecksum
import org.matomo.sdk.extra.MatomoApplication
import org.matomo.sdk.extra.TrackHelper
import java.util.Collections

/**
 * Created by allgood on 23/04/16.
 */
class OpenNoteScannerApplication : MatomoApplication() {
    private var mOptOut = true
    private val mPreferenceChangeListener = OnSharedPreferenceChangeListener { sharedPreferences, key ->
        if (key == "usage_stats") {
            mOptOut = !sharedPreferences.getBoolean("usage_stats", false)
            tracker.isOptOut = mOptOut
            if (!mOptOut) {
                trackDownload()
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocaleHelper.wrapContext(base))
    }

    override fun onCreateTrackerConfig(): TrackerBuilder {
        return TrackerBuilder.createDefault("https://stats.todobom.com/matomo.php", 2)
    }

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        initMatomo()
    }

    private fun initMatomo() {
        val mSharedPref = PreferenceManager.getDefaultSharedPreferences(this)

        // Keep telemetry strictly opt-in and disabled by default across all builds.
        mOptOut = !mSharedPref.getBoolean("usage_stats", false)
        tracker.isOptOut = mOptOut
        mSharedPref.registerOnSharedPreferenceChangeListener(mPreferenceChangeListener)

        if (BuildConfig.DEBUG) {
            tracker.dryRunTarget = Collections.synchronizedList(ArrayList())
        }

        if (!mOptOut) {
            trackDownload()
        }
    }

    private fun trackDownload() {
        TrackHelper.track().download().identifier(ApkChecksum(this)).with(tracker)
    }
}

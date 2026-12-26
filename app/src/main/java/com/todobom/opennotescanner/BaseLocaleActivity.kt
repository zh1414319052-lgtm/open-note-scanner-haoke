package com.todobom.opennotescanner

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.appbar.MaterialToolbar
import com.todobom.opennotescanner.helpers.AppLocaleHelper

/**
 * Base Activity enforcing:
 * 1) System primary-language contract (first-item zh -> Simplified Chinese, else -> English)
 * 2) Unified Style B (Swiss Porcelain & Pine) Edge-to-Edge system bar polarity & MaterialToolbar setup
 */
abstract class BaseLocaleActivity : AppCompatActivity() {
    private var appliedLanguageTag: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedLanguageTag = AppLocaleHelper.currentTargetLanguageTag()
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        val latestTag = AppLocaleHelper.currentTargetLanguageTag()
        if (appliedLanguageTag != null && appliedLanguageTag != latestTag) {
            appliedLanguageTag = latestTag
            recreate()
        }
    }

    protected fun isNightModeActive(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    protected fun applySwissSystemBars(
        forceDarkBars: Boolean = false,
        @ColorRes navBarColorRes: Int = R.color.swiss_bg
    ) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val lightIcons = !forceDarkBars && !isNightModeActive()
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = lightIcons
        controller.isAppearanceLightNavigationBars = !isNightModeActive()
        window.decorView.setBackgroundColor(ContextCompat.getColor(this, navBarColorRes))
    }

    protected fun setupSwissToolbar(
        titleText: CharSequence? = null,
        toolbarId: Int = R.id.swissToolbar
    ): MaterialToolbar? {
        val toolbar = findViewById<MaterialToolbar>(toolbarId) ?: return null
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayShowHomeEnabled(true)
            setDisplayHomeAsUpEnabled(true)
            if (titleText != null) {
                title = titleText
            }
            subtitle = null
        }
        return toolbar
    }

    protected fun openExternalUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser_found, Toast.LENGTH_SHORT).show()
        }
    }
}
